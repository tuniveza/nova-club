// Same package as the screens, so they can share the colours and pieces
package uk.co.novacane.novaclub

// Tap to Pay: the phone itself is the card reader. The client taps their card (or phone) on the
// back of it and Stripe takes the payment.
//
// How it fits together:
//   Nova Bot (src/nova/club-terminal.js) hands out Stripe's connection tokens and makes each payment,
//   so the Stripe secret key never lives in the app. The Stripe Terminal SDK then reads the card.
//
// Test mode (debug builds, and release builds until the studio's key is added): Stripe TEST mode, no real money. The reader is Stripe's simulated one,
//   so it works on any phone, and "Run full test" checks every step with Stripe's test cards.
// Live mode (release builds with the studio's key, novaclub.terminalKey): real money and this phone's NFC.

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import com.stripe.stripeterminal.Terminal
import com.stripe.stripeterminal.external.callable.Callback
import com.stripe.stripeterminal.external.callable.ConnectionTokenCallback
import com.stripe.stripeterminal.external.callable.ConnectionTokenProvider
import com.stripe.stripeterminal.external.callable.DiscoveryListener
import com.stripe.stripeterminal.external.callable.PaymentIntentCallback
import com.stripe.stripeterminal.external.callable.ReaderCallback
import com.stripe.stripeterminal.external.callable.TapToPayReaderListener
import com.stripe.stripeterminal.external.callable.TerminalListener
import com.stripe.stripeterminal.external.models.CollectPaymentIntentConfiguration
import com.stripe.stripeterminal.external.models.ConnectionConfiguration.TapToPayConnectionConfiguration
import com.stripe.stripeterminal.external.models.ConnectionTokenException
import com.stripe.stripeterminal.external.models.CustomerCancellation
import com.stripe.stripeterminal.external.models.DiscoveryConfiguration.TapToPayDiscoveryConfiguration
import com.stripe.stripeterminal.external.models.PaymentIntent
import com.stripe.stripeterminal.external.models.PaymentIntentStatus
import com.stripe.stripeterminal.external.models.Reader
import com.stripe.stripeterminal.external.models.SimulatedCard
import com.stripe.stripeterminal.external.models.SimulatedCardType
import com.stripe.stripeterminal.external.models.SimulatorConfiguration
import com.stripe.stripeterminal.external.models.TapToPayUxConfiguration
import com.stripe.stripeterminal.external.models.TapUseCase
import com.stripe.stripeterminal.external.models.TerminalErrorCode
import com.stripe.stripeterminal.external.models.TerminalException
import com.stripe.stripeterminal.log.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uk.co.novacane.novaclub.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// ---------- THE MODE ----------

// Test (Stripe test mode, pretend money) or live (real money)
enum class PayMode(val wire: String) { TEST("test"), LIVE("live") }

// Debug builds are always test mode (Stripe won't run a real reader in an app that can be debugged). Release builds
// stay in test mode too until they're built with the studio's key, so they work straight away (and can read a
// physical Stripe test card on this phone's NFC); with the key they take real money.
val TAP_TO_PAY_MODE = tapToPayMode(BuildConfig.DEBUG, BuildConfig.TERMINAL_KEY)

fun tapToPayMode(debug: Boolean, studioKey: String): PayMode = if (debug || studioKey.isBlank()) PayMode.TEST else PayMode.LIVE

// The studio's name on the payment screen
const val TAP_TO_PAY_MERCHANT = "Novacane Studios"

// Nova Bot's limits for one tap (anything bigger goes through the Invoicer)
const val TAP_MIN_PENCE = 50
const val TAP_MAX_PENCE = 200_000

// "25", "25.5", "£25.50" -> 2550 pence. Null if it isn't an amount Tap to Pay can take.
fun parsePence(text: String): Int? {
    val clean = text.trim().removePrefix("£").replace(",", "").trim()
    if (!Regex("""\d{1,5}(\.\d{1,2})?""").matches(clean)) return null
    val pence = clean.toBigDecimal().movePointRight(2).toInt()
    return pence.takeIf { it in TAP_MIN_PENCE..TAP_MAX_PENCE }
}

// 2550 -> "£25.50"
fun poundsText(pence: Long): String = "£%d.%02d".format(pence / 100, pence % 100)

// ---------- NOVA BOT ----------

// Something went wrong, in words to show on screen
class TapToPayProblem(message: String) : Exception(message)

data class ServerPayment(val id: String, val clientSecret: String, val amount: Long)
data class ServerStatus(val id: String, val status: String, val amount: Long, val livemode: Boolean, val cardBrand: String?, val cardLast4: String?, val wallet: String? = null)
// One Acuity session, for linking a QR payment to it (times in ms since 1970)
data class TapSession(val id: Long, val name: String, val type: String, val start: Long, val pricePence: Int, val duePence: Int)

// Pay by QR code: a Stripe payment page the client opens on their own phone
data class QrPayment(val id: String, val url: String, val qrUrl: String, val amount: Long)   // qrUrl: the short link the QR code holds
data class QrStatus(val id: String, val status: String, val paid: Boolean, val amount: Long, val livemode: Boolean, val cardBrand: String?, val cardLast4: String?, val wallet: String?) {
    // The same shape as a card tap's answer, for the "Paid" card
    fun asServerStatus() = ServerStatus(id, if (paid) "succeeded" else status, amount, livemode, cardBrand, cardLast4, wallet)
}

// Talks to Nova Bot's /club/terminal/… and hands Stripe Terminal its connection tokens
class TapToPayDesk(
    private val baseUrl: String = STUDIO_WORKER_URL,
    val mode: PayMode = TAP_TO_PAY_MODE,
    private val phoneKey: String = BuildConfig.TERMINAL_KEY
) : ConnectionTokenProvider {
    // The studio's Stripe Terminal Location (Nova Bot says which, with each token)
    @Volatile var location: String? = null
        private set
    // A token fetched early (to learn the Location), given to Stripe the first time it asks
    @Volatile private var spareSecret: String? = null

    // Gets a token now, so the Location is known before connecting
    suspend fun prepare(): String = withContext(Dispatchers.IO) {
        val reply = post("/club/terminal/connection-token", JSONObject())
        spareSecret = reply.getString("secret")
        reply.getString("location").also { location = it }
    }

    // Stripe asks for a token whenever it needs one (fetched on a thread of its own, never the screen's)
    override fun fetchConnectionToken(callback: ConnectionTokenCallback) {
        spareSecret?.let { spareSecret = null; callback.onSuccess(it); return }
        Thread {
            try {
                val reply = post("/club/terminal/connection-token", JSONObject())
                location = reply.getString("location")
                callback.onSuccess(reply.getString("secret"))
            } catch (e: Exception) {
                callback.onFailure(ConnectionTokenException(e.message ?: "Couldn't reach Nova Bot", e))
            }
        }.start()
    }

    // A payment waiting for the card
    suspend fun createPayment(pence: Int, note: String = ""): ServerPayment = withContext(Dispatchers.IO) {
        val reply = post("/club/terminal/payments", JSONObject().put("amount", pence).put("note", note))
        ServerPayment(reply.getString("id"), reply.getString("client_secret"), reply.getLong("amount"))
    }

    // What Stripe says about a payment now (the proof it's really paid)
    suspend fun status(id: String): ServerStatus = withContext(Dispatchers.IO) {
        val reply = call("GET", "/club/terminal/payments/$id?mode=${mode.wire}", null)
        val card = reply.optJSONObject("card")
        ServerStatus(reply.getString("id"), reply.getString("status"), reply.getLong("amount"), reply.optBoolean("livemode"), card?.optString("brand"), card?.optString("last4"))
    }

    // Whether this build can see the studio's sessions (it needs the studio's key: they have clients' names)
    val canListSessions get() = phoneKey.isNotBlank()

    // Today's and the coming week's Acuity sessions, soonest first
    suspend fun sessions(): List<TapSession> = withContext(Dispatchers.IO) {
        val list = call("GET", "/club/terminal/sessions?mode=${mode.wire}&days=7", null).getJSONArray("sessions")
        (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            TapSession(
                o.getLong("id"), o.optString("name"), o.optString("type"),
                runCatching { java.time.Instant.parse(o.getString("start")).toEpochMilli() }.getOrDefault(0L),
                o.optInt("pricePence"), o.optInt("duePence")
            )
        }
    }

    // Pay by QR code: makes the payment page (open for 30 minutes), linked to an Acuity session if one's given
    suspend fun createQr(pence: Int, note: String = "", session: TapSession? = null): QrPayment = withContext(Dispatchers.IO) {
        val body = JSONObject().put("amount", pence).put("note", note)
        if (session != null) body.put("appointment", session.id)
        val reply = post("/club/terminal/qr", body)
        QrPayment(reply.getString("id"), reply.getString("url"), reply.optString("qr_url").ifBlank { reply.getString("url") }, reply.getLong("amount"))
    }

    // Whether the client has paid on their phone yet
    suspend fun qrStatus(id: String): QrStatus = withContext(Dispatchers.IO) {
        val reply = call("GET", "/club/terminal/qr/$id?mode=${mode.wire}", null)
        val card = reply.optJSONObject("card")
        QrStatus(
            reply.getString("id"), reply.getString("status"), reply.optBoolean("paid"), reply.optLong("amount"), reply.optBoolean("livemode"),
            card?.optString("brand"), card?.optString("last4"), card?.optString("wallet")?.takeIf { it.isNotBlank() && it != "null" }
        )
    }

    // Stops a QR payment page taking money (a paid one stays paid). Returns its status afterwards.
    suspend fun cancelQr(id: String): String = withContext(Dispatchers.IO) {
        post("/club/terminal/qr/$id/cancel", JSONObject()).getString("status")
    }

    private fun post(path: String, body: JSONObject) = call("POST", path, body.put("mode", mode.wire))

    private fun call(method: String, path: String, body: JSONObject?): JSONObject {
        val connection = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            // The studio's key: needed for live money, and for anything with clients' details (the session list)
            if (phoneKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $phoneKey")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(body.toString().toByteArray()) }
            }
        }
        try {
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (code !in 200..299) throw TapToPayProblem(json?.optString("error")?.takeIf { it.isNotBlank() } ?: "Nova Bot answered $code")
            return json ?: throw TapToPayProblem("Nova Bot's answer wasn't readable")
        } finally {
            connection.disconnect()
        }
    }
}

// ---------- STRIPE TERMINAL ----------

// Stripe's own tap screen (the one that says "hold the card here", and the simulated one in test mode). Stripe
// draws it in its own locked-down process, so it can't be redrawn, only coloured: dark, like deep space, with
// Novacane pink for the tap target, corona gold when it's paid, and signal red when it isn't. The tap target
// stays where Stripe finds this phone's NFC.
val NOVA_TAP_SCREEN: TapToPayUxConfiguration = TapToPayUxConfiguration.Builder()
    .darkMode(TapToPayUxConfiguration.DarkMode.DARK)
    .colors(
        TapToPayUxConfiguration.ColorScheme.Builder()
            .primary(TapToPayUxConfiguration.Color.Value(NovaPink.toArgb()))
            .success(TapToPayUxConfiguration.Color.Value(NovaCorona.toArgb()))
            .error(TapToPayUxConfiguration.Color.Value(NovaSignal.toArgb()))
            .build()
    )
    .tapZone(TapToPayUxConfiguration.TapZone.Default)
    .build()

// One desk for the whole app (Stripe Terminal can only be started once per app)
object TapToPay {
    val desk = TapToPayDesk()
    // Whether the connected reader is the simulated one
    private var connectedSimulated: Boolean? = null

    // Starts Stripe Terminal (once), with Stripe's tap screen in the Novacane colours
    fun start(context: Context) {
        if (!Terminal.isInitialized()) {
            Terminal.init(context.applicationContext, LogLevel.WARNING, desk, object : TerminalListener {}, null)
            Terminal.getInstance().setTapToPayUxConfiguration(NOVA_TAP_SCREEN)
        }
    }

    // Makes sure the Tap to Pay reader is connected (simulated, or this phone's NFC). Returns it.
    suspend fun connect(simulated: Boolean): Reader {
        val terminal = Terminal.getInstance()
        val already = terminal.connectedReader
        if (already != null && connectedSimulated == simulated) return already
        if (already != null) suspendCallback<Unit> { done -> terminal.disconnectReader(done.unit()) }
        val location = desk.location ?: desk.prepare()
        val reader = discover(simulated)
        val config = TapToPayConnectionConfiguration(TapUseCase.Pay(location), true, object : TapToPayReaderListener {}, TAP_TO_PAY_MERCHANT)
        val connected = suspendCallback<Reader> { done ->
            terminal.connectReader(reader, config, object : ReaderCallback {
                override fun onSuccess(reader: Reader) = done.ok(reader)
                override fun onFailure(e: TerminalException) = done.fail(e)
            })
        }
        connectedSimulated = simulated
        return connected
    }

    // Finds the Tap to Pay reader (there's only ever this phone, or the simulated one)
    private suspend fun discover(simulated: Boolean): Reader = suspendCancellableCoroutine { cont ->
        val cancelable = Terminal.getInstance().discoverReaders(
            TapToPayDiscoveryConfiguration(simulated),
            object : DiscoveryListener {
                override fun onUpdateDiscoveredReaders(readers: List<Reader>) {
                    readers.firstOrNull()?.let { if (cont.isActive) cont.resume(it) }
                }
            },
            object : Callback {
                override fun onSuccess() {
                    if (cont.isActive) cont.resumeWithException(TapToPayProblem("No Tap to Pay reader was found on this phone"))
                }
                override fun onFailure(e: TerminalException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        )
        cont.invokeOnCancellation { cancelable.cancel(object : Callback { override fun onSuccess() {}; override fun onFailure(e: TerminalException) {} }) }
    }

    // Which card the simulated reader pretends was tapped (test mode only)
    fun simulateCard(type: SimulatedCardType) {
        Terminal.getInstance().simulatorConfiguration = SimulatorConfiguration(simulatedCard = SimulatedCard(type))
    }

    // Takes one payment: Nova Bot makes it, the card is tapped, Stripe confirms it. Returns Stripe's own word on it.
    suspend fun charge(pence: Int, note: String, simulated: Boolean, onStage: (String) -> Unit = {}): ServerStatus {
        onStage("Connecting the reader")
        connect(simulated)
        onStage("Getting the payment ready")
        val payment = desk.createPayment(pence, note)
        val intent = suspendCallback<PaymentIntent> { done -> Terminal.getInstance().retrievePaymentIntent(payment.clientSecret, done.intent()) }
        onStage(if (simulated) "Tapping the test card" else "Hold the card to the back of the phone")
        val processed = suspendCallback<PaymentIntent> { done -> Terminal.getInstance().processPaymentIntent(intent, callback = done.intent()) }
        onStage("Checking with Stripe")
        val status = desk.status(payment.id)
        if (processed.status != PaymentIntentStatus.SUCCEEDED && status.status != "succeeded") {
            throw TapToPayProblem("Stripe says the payment is ${status.status.replace('_', ' ')}")
        }
        return status
    }
}

// What a step of a Terminal call hands back
private class Done<T>(val ok: (T) -> Unit, val fail: (Throwable) -> Unit)

private fun Done<Unit>.unit() = object : Callback {
    override fun onSuccess() = ok(Unit)
    override fun onFailure(e: TerminalException) = fail(e)
}

private fun Done<PaymentIntent>.intent() = object : PaymentIntentCallback {
    override fun onSuccess(paymentIntent: PaymentIntent) = ok(paymentIntent)
    override fun onFailure(e: TerminalException) = fail(e)
}

// Turns one of Stripe's callbacks into a plain suspend call
private suspend fun <T> suspendCallback(start: (Done<T>) -> Unit): T = suspendCancellableCoroutine { cont ->
    start(Done({ if (cont.isActive) cont.resume(it) }, { if (cont.isActive) cont.resumeWithException(it) }))
}

// Stripe's error, in words for the screen (the ones a person can fix themselves say how)
fun tapToPayMessage(e: Throwable): String = when (e) {
    is TerminalException -> when (e.errorCode) {
        TerminalErrorCode.TAP_TO_PAY_INSECURE_ENVIRONMENT ->
            "Stripe won't take real payments while Developer options are on (or the screen is being recorded or shared). Turn Developer options off in Settings → System, then try again. Stripe says: ${e.errorMessage}"
        TerminalErrorCode.TAP_TO_PAY_NFC_DISABLED -> "NFC is off. Turn it on in Settings → Connected devices, then try again."
        TerminalErrorCode.LOCATION_SERVICES_DISABLED -> "Location is off. Turn it on in Settings → Location: Stripe checks where each payment happens."
        TerminalErrorCode.TAP_TO_PAY_UNSUPPORTED_DEVICE, TerminalErrorCode.TAP_TO_PAY_UNSUPPORTED_PROCESSOR ->
            "This phone can't be used for Tap to Pay. Stripe needs an NFC phone it supports."
        TerminalErrorCode.TAP_TO_PAY_UNSUPPORTED_ANDROID_VERSION -> "Tap to Pay needs Android 13 or newer. Update the phone, then try again."
        TerminalErrorCode.TAP_TO_PAY_DEVICE_TAMPERED ->
            "Stripe's security check couldn't confirm this phone is a genuine, unmodified Android phone, so it won't take real payments on it. Stripe says: ${e.errorMessage}"
        TerminalErrorCode.STRIPE_API_CONNECTION_ERROR -> "Couldn't reach Stripe. Check the internet connection, then try again."
        else -> e.errorMessage.ifBlank { e.errorCode.toString() }
    }
    else -> e.message ?: e.toString()
}

// ---------- THE FULL TEST ----------

// One line of the full test's checklist
enum class StepState { WAITING, RUNNING, PASSED, FAILED }
data class TestStep(val title: String, val state: StepState = StepState.WAITING, val detail: String = "")

// The full test's steps, in order
val FULL_TEST_STEPS = listOf(
    "Nova Bot gives a test connection token",
    "Stripe Terminal starts",
    "Tap to Pay reader found and connected",
    "Nova Bot makes a £1.00 test payment",
    "Visa test card tapped and paid",
    "Stripe confirms it's paid",
    "Stripe declines a declined test card",
    "Stripe confirms nothing was taken",
    "Nova Bot makes a QR code payment page",
    "A QR payment nobody paid can be cancelled"
)

// Runs every step of a test-mode payment with Stripe's simulated reader and test cards.
// onUpdate is called with the whole checklist each time a step starts or ends.
// Returns true if every step passed. Never touches real money: it refuses outside test mode.
suspend fun runFullTapToPayTest(context: Context, onUpdate: (List<TestStep>) -> Unit): Boolean {
    val steps = FULL_TEST_STEPS.map { TestStep(it) }.toMutableList()
    var at = 0
    suspend fun <T> step(work: suspend () -> Pair<T, String>): T {
        steps[at] = steps[at].copy(state = StepState.RUNNING); onUpdate(steps.toList())
        val (value, detail) = work()
        steps[at] = steps[at].copy(state = StepState.PASSED, detail = detail); onUpdate(steps.toList())
        at++
        return value
    }
    val desk = TapToPay.desk
    return try {
        if (desk.mode != PayMode.TEST) throw TapToPayProblem("The full test only runs in test mode (a debug build)")
        step { desk.prepare().let { it to "Location $it" } }
        step { TapToPay.start(context); Unit to "Ready" }
        step { TapToPay.connect(simulated = true).let { Unit to "Simulated reader ${it.serialNumber ?: ""}".trim() } }
        TapToPay.simulateCard(SimulatedCardType.VISA)
        // Steps 4 to 6 are one payment, reported a stage at a time
        val payment = step { desk.createPayment(100, "Full test").let { it to it.id } }
        val processed = step {
            val intent = suspendCallback<PaymentIntent> { done -> Terminal.getInstance().retrievePaymentIntent(payment.clientSecret, done.intent()) }
            val paid = suspendCallback<PaymentIntent> { done -> Terminal.getInstance().processPaymentIntent(intent, callback = done.intent()) }
            if (paid.status != PaymentIntentStatus.SUCCEEDED) throw TapToPayProblem("The reader left it ${paid.status}")
            paid to "${poundsText(paid.amount)} paid"
        }
        step {
            val s = desk.status(processed.id ?: payment.id)
            if (s.status != "succeeded") throw TapToPayProblem("Stripe says ${s.status}")
            if (s.livemode) throw TapToPayProblem("That was live money: stop and check Nova Bot's keys")
            if (s.amount != 100L) throw TapToPayProblem("Stripe took ${poundsText(s.amount)}, not £1.00")
            Unit to "${poundsText(s.amount)} · ${s.cardBrand ?: "card"} •••• ${s.cardLast4 ?: "????"} · test money"
        }
        // The decline: Stripe's "charge declined" test card must be turned down, and nothing taken
        TapToPay.simulateCard(SimulatedCardType.CHARGE_DECLINED)
        val declined = step {
            val made = desk.createPayment(100, "Full test (declined card)")
            val intent = suspendCallback<PaymentIntent> { done -> Terminal.getInstance().retrievePaymentIntent(made.clientSecret, done.intent()) }
            // (with "customer can cancel" on, Stripe's simulated reader reports a decline as the customer cancelling,
            // so it's turned off here to get Stripe's real answer)
            val noCancel = CollectPaymentIntentConfiguration.Builder().setCustomerCancellation(CustomerCancellation.DISABLE_IF_AVAILABLE).build()
            val refused = runCatching { suspendCallback<PaymentIntent> { done -> Terminal.getInstance().processPaymentIntent(intent, noCancel, callback = done.intent()) } }
            if (refused.getOrNull()?.status == PaymentIntentStatus.SUCCEEDED) throw TapToPayProblem("The declined test card was accepted")
            val e = refused.exceptionOrNull()
            if (e !is TerminalException || e.errorCode != TerminalErrorCode.DECLINED_BY_STRIPE_API) {
                throw TapToPayProblem("Stripe never declined it (${e?.let(::tapToPayMessage) ?: "no answer"})")
            }
            made to "Stripe declined it: ${e.errorMessage} (${e.apiError?.declineCode ?: e.apiError?.code ?: "declined"})"
        }
        step {
            val s = desk.status(declined.id)
            if (s.status == "succeeded") throw TapToPayProblem("Stripe took the declined payment")
            Unit to "Left as ${s.status.replace('_', ' ')}"
        }
        // Pay by QR code: the page is made and waiting, then cancelled so it can't take money
        val qr = step {
            val made = desk.createQr(100, "Full test (QR code)")
            if (!made.url.startsWith("https://checkout.stripe.com/")) throw TapToPayProblem("The QR code wouldn't go to Stripe: ${made.url}")
            if (!made.qrUrl.startsWith("https://")) throw TapToPayProblem("The QR code's link isn't a secure web address: ${made.qrUrl}")
            val s = desk.qrStatus(made.id)
            if (s.status != "open" || s.paid || s.livemode) throw TapToPayProblem("The page was ${s.status}${if (s.livemode) ", live" else ""}, not open in test mode")
            made to "${poundsText(made.amount)} page open on Stripe"
        }
        step {
            val status = desk.cancelQr(qr.id)
            if (status != "expired") throw TapToPayProblem("Stripe left it $status")
            if (desk.qrStatus(qr.id).paid) throw TapToPayProblem("The cancelled page says it was paid")
            Unit to "Cancelled: Stripe won't take money on it"
        }
        true
    } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        if (at < steps.size) steps[at] = steps[at].copy(state = StepState.FAILED, detail = tapToPayMessage(e))
        onUpdate(steps.toList())
        false
    } finally {
        // Back to the card that pays, for the next payment
        if (Terminal.isInitialized()) runCatching { TapToPay.simulateCard(SimulatedCardType.VISA) }
    }
}
