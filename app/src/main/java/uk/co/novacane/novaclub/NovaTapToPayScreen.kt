// Same package as the screens, so they can share the colours and pieces
package uk.co.novacane.novaclub

// The Tap to Pay screen (TapToPayActivity): the Novacane Tap to Pay picture, the amount, the button
// that takes the payment, and in test mode the "Run full test" checklist. The payments themselves are
// in NovaTapToPay.kt.

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import uk.co.novacane.novaclub.R
import kotlin.math.PI
import kotlin.math.sin

// What the picture shows
enum class TapLook { READY, WAITING, PAID, DECLINED }

// The location permissions Stripe uses (asked for together, as Android wants)
val TAP_TO_PAY_LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

// The amounts one tap away
private val presetPence = listOf(1000, 2500, 5000, 10000)

@Composable
fun TapToPayScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sound = LocalNovaSound.current
    val desk = TapToPay.desk
    val testMode = desk.mode == PayMode.TEST

    var amountText by remember { mutableStateOf("25.00") }
    val pence = parsePence(amountText)
    // Test mode can use the simulated reader (works anywhere) or this phone's own NFC with Stripe's test cards
    var simulated by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var look by remember { mutableStateOf(TapLook.READY) }
    var stage by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<ServerStatus?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var steps by remember { mutableStateOf<List<TestStep>>(emptyList()) }
    var testPassed by remember { mutableStateOf<Boolean?>(null) }
    // How the client pays: tapping their card on this phone, or scanning a QR code with their own phone (for
    // phones Stripe won't use as a card reader). Live mode starts on QR, since this phone can't read cards live.
    var byQr by remember { mutableStateOf(!testMode) }
    // The QR code on screen now, waiting for the client to pay
    var qr by remember { mutableStateOf<QrPayment?>(null) }
    // The Acuity session the payment is for (optional), and the list to pick it from
    var session by remember { mutableStateOf<TapSession?>(null) }
    var picking by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<TapSession>?>(null) }
    var sessionsProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(picking) {
        if (!picking) return@LaunchedEffect
        sessionsProblem = null
        sessions = null
        runCatching { desk.sessions() }.onSuccess { sessions = it }.onFailure { sessionsProblem = "Couldn't get the sessions from Acuity: ${tapToPayMessage(it)}" }
    }

    // While a QR code is showing, ask Nova Bot every 2 seconds whether it's been paid
    LaunchedEffect(qr?.id) {
        val showing = qr ?: return@LaunchedEffect
        while (true) {
            delay(2_000)
            val now = runCatching { desk.qrStatus(showing.id) }.getOrNull() ?: continue   // (a dropped signal: just ask again)
            if (now.paid) {
                result = now.asServerStatus(); look = TapLook.PAID; qr = null
                sound?.play(Sfx.CONFIRM)
                break
            }
            if (now.status == "expired") {
                problem = "That QR code ran out before anyone paid. Nothing was taken: show a new one."; look = TapLook.READY; qr = null
                break
            }
        }
    }

    // Stripe needs the phone's location for every payment (it's how card fraud is kept down). Approximate
    // location is enough from Android 12 (Stripe only asks for precise location on older phones).
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        val next = afterPermission
        afterPermission = null
        if (answers.values.any { it }) next?.invoke() else problem = "Tap to Pay needs location access: Stripe checks where each payment happens."
    }
    fun withLocation(action: () -> Unit) {
        val has = TAP_TO_PAY_LOCATION.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (has) action() else { problem = null; afterPermission = action; askLocation.launch(TAP_TO_PAY_LOCATION) }
    }

    fun takePayment() = withLocation {
        val amount = pence ?: return@withLocation
        busy = true; look = TapLook.WAITING; result = null; problem = null
        scope.launch {
            try {
                TapToPay.start(context)
                if (testMode && simulated) TapToPay.simulateCard(com.stripe.stripeterminal.external.models.SimulatedCardType.VISA)
                result = TapToPay.charge(amount, "Nova Club", simulated = testMode && simulated) { stage = it }
                look = TapLook.PAID
                sound?.play(Sfx.CONFIRM)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                look = TapLook.DECLINED
                problem = tapToPayMessage(e)
                sound?.play(Sfx.CLASH)
            } finally {
                busy = false; stage = ""
            }
        }
    }

    fun showQr() {
        val amount = pence ?: return
        busy = true; result = null; problem = null
        scope.launch {
            try {
                qr = desk.createQr(amount, "Nova Club", session)
                look = TapLook.WAITING
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = tapToPayMessage(e)
                sound?.play(Sfx.CLASH)
            } finally {
                busy = false
            }
        }
    }

    // Stops the QR code taking money (if the client paid at that very moment, the payment shows instead)
    fun cancelQr() {
        val showing = qr ?: return
        busy = true
        scope.launch {
            try {
                val status = desk.cancelQr(showing.id)
                if (status == "complete") { result = desk.qrStatus(showing.id).asServerStatus(); look = TapLook.PAID } else look = TapLook.READY
                qr = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = "Couldn't cancel it: ${tapToPayMessage(e)}"
            } finally {
                busy = false
            }
        }
    }

    fun runFullTest() = withLocation {
        busy = true; testPassed = null; result = null; problem = null; look = TapLook.WAITING
        scope.launch {
            try {
                val ok = runFullTapToPayTest(context) { steps = it }
                testPassed = ok
                look = if (ok) TapLook.PAID else TapLook.DECLINED
                sound?.play(if (ok) Sfx.CONFIRM else Sfx.CLASH)
            } finally {
                busy = false
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // A back arrow in the top-left corner, back to the app
        Box(modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Nova Club", tint = NovaBlush)
            }
        }
        ScreenTitle("Tap to Pay", "$TAP_TO_PAY_MERCHANT · Stripe")
        ModeBadge(testMode)
        val showing = qr
        if (showing != null) {
            // The QR code, waiting for the client to scan it and pay on their phone
            QrCodeCard(showing.qrUrl)
            Text("Scan with your phone's camera to pay ${poundsText(showing.amount)}", color = NovaBlush, fontSize = 15.sp)
            session?.let { Text("For ${it.name} · ${it.type} · ${sessionWhen(it.start)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text("Waiting for payment…", fontFamily = SourceCodePro, fontSize = 11.sp, letterSpacing = 2.sp, color = NovaCorona, maxLines = 1, softWrap = false)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { cancelQr() }, enabled = !busy, modifier = Modifier.testTag("cancelQr")) { Text("Cancel", maxLines = 1, softWrap = false) }
                // Paying on this phone instead (the studio's own card, or trying it out)
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(showing.url))) }) { Text("Open on this phone", color = NovaPink, maxLines = 1, softWrap = false) }
            }
        } else {
            TapToPayGraphic(look, modifier = Modifier.fillMaxWidth().height(210.dp))

            // The amount: a few one-tap amounts, or type any other
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presetPence.forEach { p ->
                    FilterChip(
                        selected = pence == p,
                        onClick = { amountText = "%d.%02d".format(p / 100, p % 100) },
                        label = { Text(poundsText(p.toLong()).removeSuffix(".00"), maxLines = 1, softWrap = false) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = NovaMagenta.copy(alpha = 0.45f))
                    )
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it.take(9) },
                label = { Text("Amount (£)", maxLines = 1) },
                prefix = { Text("£") },
                singleLine = true,
                isError = pence == null,
                supportingText = { if (pence == null) Text("From £0.50 to £2,000", maxLines = 1) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(220.dp).testTag("amount")
            )
            // How the client pays
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !byQr, onClick = { byQr = false }, label = { Text("Tap card", maxLines = 1, softWrap = false) })
                FilterChip(selected = byQr, onClick = { byQr = true }, label = { Text("QR code", maxLines = 1, softWrap = false) })
            }
            // QR payments can be for one of the studio's Acuity sessions
            if (byQr && desk.canListSessions) {
                val chosen = session
                if (chosen == null) {
                    OutlinedButton(onClick = { picking = !picking }, enabled = !busy) { Text(if (picking) "Close the sessions" else "Pick a session", maxLines = 1, softWrap = false) }
                } else {
                    SessionRow(chosen, selected = true, onClick = { picking = true })
                    TextButton(onClick = { session = null }) { Text("Not for a session", color = NovaPink, maxLines = 1, softWrap = false) }
                }
                if (picking) {
                    SessionPicker(sessions, sessionsProblem) { s ->
                        session = s; picking = false
                        if (s.duePence >= TAP_MIN_PENCE) amountText = "%d.%02d".format(s.duePence / 100, s.duePence % 100)
                    }
                }
            }
            if (testMode && !byQr) {
                // Which reader to test with
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = simulated, onClick = { simulated = true }, label = { Text("Simulated", maxLines = 1, softWrap = false) })
                    FilterChip(selected = !simulated, onClick = { simulated = false }, label = { Text("Phone NFC", maxLines = 1, softWrap = false) })
                }
            }
            Button(onClick = { if (byQr) showQr() else takePayment() }, enabled = !busy && pence != null, modifier = Modifier.testTag("take")) {
                val amount = pence?.let { poundsText(it.toLong()) }
                Text(
                    when {
                        amount == null -> "Take payment"
                        byQr -> "Show QR for $amount"
                        else -> "Take $amount"
                    },
                    maxLines = 1, softWrap = false
                )
            }
        }
        if (stage.isNotBlank()) Text(stage, color = NovaBlush, fontSize = 14.sp)
        problem?.let { Text(it, color = NovaSignal, fontSize = 14.sp, modifier = Modifier.testTag("problem")) }
        result?.let { PaidCard(it) }

        if (testMode) {
            StarDivider(modifier = Modifier.padding(top = 4.dp))
            Text(
                "The full test runs a £1.00 payment, a declined card and a QR code payment page through Nova Bot, Stripe and the simulated reader. Test money only. When Stripe's test screen says \"Press to simulate success\", tap it once each time.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
            OutlinedButton(onClick = { runFullTest() }, enabled = !busy, modifier = Modifier.testTag("fullTest")) {
                Text("Run full test", maxLines = 1, softWrap = false)
            }
            if (steps.isNotEmpty()) TestChecklist(steps, testPassed)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

// TEST MODE (gold) or LIVE (signal red), so nobody mistakes one for the other
@Composable
private fun ModeBadge(testMode: Boolean) {
    val color = if (testMode) NovaCorona else NovaSignal
    Text(
        if (testMode) "TEST MODE · NOT REAL MONEY" else "LIVE · REAL MONEY",
        fontFamily = SourceCodePro,
        fontSize = 11.sp,
        letterSpacing = 2.sp,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .padding(top = 2.dp)
            .semantics { contentDescription = if (testMode) "Test mode" else "Live mode" }
    )
}

// What Stripe says was paid
@Composable
private fun PaidCard(status: ServerStatus) {
    NovaCard {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Paid ${poundsText(status.amount)}", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = NovaPink, modifier = Modifier.testTag("paid"))
            val wallet = status.wallet?.let { w -> w.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) } + " · " }.orEmpty()
            Text("$wallet${(status.cardBrand ?: "Card").replaceFirstChar { it.uppercase() }} •••• ${status.cardLast4 ?: "????"}${if (status.livemode) "" else " · test money"}", color = NovaBlush)
            Text(status.id, fontFamily = SourceCodePro, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// The full test's checklist: each step with a tick, a cross, or a dot while it runs
@Composable
private fun TestChecklist(steps: List<TestStep>, passed: Boolean?) {
    NovaCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            steps.forEach { s ->
                val (mark, color) = when (s.state) {
                    StepState.WAITING -> "○" to NovaMuted.copy(alpha = 0.5f)
                    StepState.RUNNING -> "◉" to NovaPink
                    StepState.PASSED -> "✓" to NovaCorona
                    StepState.FAILED -> "✕" to NovaSignal
                }
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                    Text(mark, color = color, fontSize = 16.sp, modifier = Modifier.width(24.dp))
                    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.weight(1f)) {
                        Text(s.title, color = if (s.state == StepState.WAITING) NovaMuted else NovaWhite, fontSize = 14.sp)
                        if (s.detail.isNotBlank()) Text(s.detail, color = if (s.state == StepState.FAILED) NovaSignal else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
            when (passed) {
                true -> Text("All ${steps.size} steps passed", color = NovaCorona, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().testTag("testPassed"))
                false -> Text("The test stopped: see the red step", color = NovaSignal, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().testTag("testFailed"))
                null -> {}
            }
        }
    }
}

// ---------- THE SESSIONS ----------

// "Today, 13:00", "Tomorrow, 10:00" or "Wed 22 Oct, 14:00", in UK time
fun sessionWhen(ms: Long): String {
    val zone = java.time.ZoneId.of("Europe/London")
    val at = java.time.Instant.ofEpochMilli(ms).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val time = at.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    return when (at.toLocalDate()) {
        today -> "Today, $time"
        today.plusDays(1) -> "Tomorrow, $time"
        else -> at.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.UK))
    }
}

// The list of today's and the week's sessions to pick from
@Composable
private fun SessionPicker(sessions: List<TapSession>?, problem: String?, onPick: (TapSession) -> Unit) {
    NovaCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            when {
                problem != null -> Text(problem, color = NovaSignal, fontSize = 14.sp)
                sessions == null -> Text("Getting the sessions from Acuity…", color = NovaBlush, fontSize = 14.sp)
                sessions.isEmpty() -> Text("No sessions booked in Acuity today or this week.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                else -> sessions.forEach { s -> SessionRow(s, selected = false, onClick = { onPick(s) }) }
            }
        }
    }
}

// One session: when, who, what, and what's still due
@Composable
private fun SessionRow(s: TapSession, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) NovaMagenta.copy(alpha = 0.28f) else NovaVoid.copy(alpha = 0.35f))
            .border(1.dp, if (selected) NovaPink.copy(alpha = 0.7f) else NovaMuted.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(horizontalAlignment = Alignment.Start, modifier = Modifier.weight(1f)) {
            Text(sessionWhen(s.start), fontFamily = SourceCodePro, fontSize = 11.sp, letterSpacing = 1.sp, color = NovaCorona, maxLines = 1, softWrap = false)
            Text(s.name.ifBlank { "No name" }, color = NovaWhite, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.type, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (s.duePence > 0) "${poundsText(s.duePence.toLong())} due" else "Paid",
            color = if (s.duePence > 0) NovaPink else NovaCorona, fontSize = 14.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

// ---------- THE QR CODE ----------

// A QR code of the payment page in Novacane colours: dark plum squares and purple corner markers on a near-white
// card (scanners need the strong contrast), with the Novacane sigil and name under it. (Not in the middle: there it
// covers the code's own centre marker, and scanners couldn't read it.)
@Composable
fun QrCodeCard(url: String, modifier: Modifier = Modifier) {
    val matrix = remember(url) {
        QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    }
    val sigil = painterResource(R.drawable.novacane_logo)
    val shape = RoundedCornerShape(22.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(268.dp)
            .border(2.dp, Brush.linearGradient(listOf(NovaPink, NovaMagenta, NovaPurple)), shape)
            .clip(shape)
            .background(QR_PAPER)
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 14.dp)
            .semantics { contentDescription = "QR code: scan it to pay" }
    ) {
        Canvas(modifier = Modifier.size(248.dp)) {
            // A clear border of 4 squares all round (what scanners expect), then the code, square by square.
            // Squares fill their cell exactly, so neighbours join up the way scanners read them.
            val n = matrix.width
            val cell = size.minDimension / (n + 8)
            val start = Offset(4 * cell, 4 * cell)
            fun finder(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
            for (y in 0 until n) for (x in 0 until n) {
                if (matrix[x, y] && !finder(x, y)) drawRect(QR_INK, start + Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
            // The three corner markers in Novacane purple, only gently rounded so they still read as squares
            for ((fx, fy) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
                val o = start + Offset(fx * cell, fy * cell)
                drawRoundRect(QR_CORNER, o + Offset(cell / 2, cell / 2), Size(cell * 6, cell * 6), CornerRadius(cell * 0.7f), style = Stroke(width = cell))
                drawRoundRect(QR_INK, o + Offset(cell * 2, cell * 2), Size(cell * 3, cell * 3), CornerRadius(cell * 0.4f))
            }
        }
        // The sigil and the studio's name, under the code
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(24.dp).clip(RoundedCornerShape(50)).background(NovaPlumDeep)) {
                Image(sigil, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text("  NOVACANE STUDIOS", fontFamily = SourceCodePro, fontSize = 11.sp, letterSpacing = 2.sp, color = QR_INK, maxLines = 1, softWrap = false)
        }
    }
}

// The QR code's paper and ink: a warm near-white and a deep plum, far enough apart for any phone camera
private val QR_PAPER = Color(0xFFFFF8FC)
private val QR_INK = Color(0xFF1C0F24)
// The corner markers: Novacane purple, darkened just enough to keep strong contrast on the paper
private val QR_CORNER = Color(0xFF5A1466)

// ---------- THE PICTURE ----------

// A Novacane phone with a card gliding in to touch it and contactless waves between them: magenta
// and purple, pink waves, a gold chip. Waiting: the waves pulse. Paid: a gold ring and a tick. Declined: red.
@Composable
fun TapToPayGraphic(look: TapLook, modifier: Modifier = Modifier) {
    val clock = rememberSecondsClock()
    Canvas(modifier = modifier.semantics { contentDescription = "Tap to Pay: hold the card to the back of the phone" }) {
        val t = clock.value
        val c = Offset(size.width / 2f, size.height / 2f)
        val unit = size.height / 210f

        // A soft magenta and purple glow behind it all
        drawCircle(Brush.radialGradient(listOf(NovaMagenta.copy(alpha = 0.35f), Color.Transparent), center = c, radius = 150f * unit), radius = 150f * unit, center = c)
        drawCircle(Brush.radialGradient(listOf(NovaPurple.copy(alpha = 0.3f), Color.Transparent), center = c + Offset(-40f * unit, 20f * unit), radius = 110f * unit), radius = 110f * unit, center = c + Offset(-40f * unit, 20f * unit))

        // The phone, a little to the left, tilted
        val phoneSize = Size(78f * unit, 150f * unit)
        val phoneCentre = c + Offset(-38f * unit, 0f)
        rotate(-8f, pivot = phoneCentre) { phone(phoneCentre, phoneSize, unit, t, look) }

        // The card glides in from the right towards the phone (and rests against it once paid)
        val glide = when (look) {
            TapLook.PAID -> 1f
            TapLook.WAITING -> 0.55f + 0.45f * ((sin(t * 2.2f) + 1f) / 2f)
            else -> 0.35f + 0.1f * sin(t * 1.3f)
        }
        val cardCentre = c + Offset((95f - 55f * glide) * unit, (12f - 6f * glide) * unit)

        // Contactless waves from the card to the phone
        val waveColor = if (look == TapLook.DECLINED) NovaSignal else NovaPink
        val speed = if (look == TapLook.WAITING) 1.6f else 0.7f
        for (i in 0 until 3) {
            val phase = ((t * speed + i / 3f) % 1f)
            val r = (18f + 34f * phase) * unit
            drawArc(
                color = waveColor.copy(alpha = (1f - phase) * 0.85f),
                startAngle = 140f, sweepAngle = 80f, useCenter = false,
                topLeft = cardCentre - Offset(r + 10f * unit, r), size = Size(r * 2, r * 2),
                style = Stroke(width = 3f * unit, cap = StrokeCap.Round)
            )
        }
        rotate(12f - 6f * glide, pivot = cardCentre) { card(cardCentre, unit) }

        // Paid: a gold ring opening out from the phone, and a tick
        if (look == TapLook.PAID) {
            val ring = ((t * 0.8f) % 1f)
            drawCircle(NovaCorona.copy(alpha = (1f - ring) * 0.7f), radius = (40f + 60f * ring) * unit, center = phoneCentre, style = Stroke(width = 2.5f * unit))
            tick(phoneCentre + Offset(0f, -6f * unit), 20f * unit, NovaCorona)
        }
    }
}

private fun DrawScope.phone(centre: Offset, s: Size, unit: Float, t: Float, look: TapLook) {
    val topLeft = centre - Offset(s.width / 2, s.height / 2)
    // Body: deep plum with a magenta-to-purple rim
    drawRoundRect(NovaPlumDeep, topLeft, s, CornerRadius(16f * unit))
    drawRoundRect(Brush.linearGradient(listOf(NovaMagenta, NovaPurple, NovaIndigo), topLeft, topLeft + Offset(s.width, s.height)), topLeft, s, CornerRadius(16f * unit), style = Stroke(width = 3f * unit))
    // Screen: the Novacane sweep
    val inset = 7f * unit
    val screenTopLeft = topLeft + Offset(inset, inset * 2)
    val screen = Size(s.width - inset * 2, s.height - inset * 4)
    drawRoundRect(NovaCardGradient, screenTopLeft, screen, CornerRadius(10f * unit))
    // The contactless sign on the screen, breathing gently
    if (look != TapLook.PAID) {
        val pulse = 0.75f + 0.25f * ((sin(t * 2f * PI.toFloat() * 0.5f) + 1f) / 2f)
        val signColor = (if (look == TapLook.DECLINED) NovaSignal else NovaBlush).copy(alpha = pulse)
        val sign = centre + Offset(-10f * unit, -4f * unit)
        drawCircle(signColor, radius = 3.5f * unit, center = sign)
        for (i in 1..3) {
            val r = (8f + 8f * i) * unit
            drawArc(signColor, -45f, 90f, false, sign - Offset(r, r), Size(r * 2, r * 2), style = Stroke(width = 3f * unit, cap = StrokeCap.Round))
        }
    }
    // Earpiece
    drawRoundRect(NovaVoid, centre + Offset(-10f * unit, -s.height / 2 + 6f * unit), Size(20f * unit, 3f * unit), CornerRadius(2f * unit))
}

private fun DrawScope.card(centre: Offset, unit: Float) {
    val s = Size(84f * unit, 54f * unit)
    val topLeft = centre - Offset(s.width / 2, s.height / 2)
    drawRoundRect(Brush.linearGradient(listOf(NovaPink, NovaMagenta, NovaPurple), topLeft, topLeft + Offset(s.width, s.height)), topLeft, s, CornerRadius(8f * unit))
    drawRoundRect(NovaBlush.copy(alpha = 0.5f), topLeft, s, CornerRadius(8f * unit), style = Stroke(width = 1.2f * unit))
    // Gold chip
    drawRoundRect(NovaCorona, topLeft + Offset(10f * unit, 16f * unit), Size(15f * unit, 12f * unit), CornerRadius(2.5f * unit))
    // Number, as soft dashes
    for (i in 0 until 4) drawRoundRect(NovaWhite.copy(alpha = 0.7f), topLeft + Offset((10f + 17f * i) * unit, 38f * unit), Size(13f * unit, 3f * unit), CornerRadius(1.5f * unit))
}

private fun DrawScope.tick(centre: Offset, r: Float, color: Color) {
    drawCircle(NovaVoid.copy(alpha = 0.6f), radius = r * 1.2f, center = centre)
    drawCircle(color, radius = r * 1.2f, center = centre, style = Stroke(width = r * 0.14f))
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(centre.x - r * 0.5f, centre.y)
        lineTo(centre.x - r * 0.12f, centre.y + r * 0.4f)
        lineTo(centre.x + r * 0.55f, centre.y - r * 0.38f)
    }
    drawPath(path, color, style = Stroke(width = r * 0.2f, cap = StrokeCap.Round))
}

// A small pill on Home that opens Tap to Pay
@Composable
fun TapToPayPill(onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 8.dp)
            .clip(shape)
            .background(NovaMagenta.copy(alpha = 0.3f))
            .border(1.dp, NovaPink.copy(alpha = 0.6f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 5.dp)
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            for (i in 1..3) {
                val r = size.minDimension * 0.3f * i
                drawArc(NovaPink, -45f, 90f, false, Offset(-r + 2f, size.height / 2 - r), Size(r * 2, r * 2), style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Text(" TAP TO PAY", fontFamily = SourceCodePro, fontSize = 10.sp, letterSpacing = 1.sp, color = NovaBlush, maxLines = 1, softWrap = false)
    }
}
