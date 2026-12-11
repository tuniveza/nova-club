package uk.co.novacane.novaclub

import android.app.Application
import com.stripe.stripeterminal.TerminalApplicationDelegate
import com.stripe.stripeterminal.taptopay.TapToPay

// The app as a whole. Stripe's Tap to Pay runs in a separate, locked-down process that makes its own
// copy of this class: that copy does nothing, so none of our code runs next to the card reader.
class NovaClubApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (TapToPay.isInTapToPayProcess()) return
        // Lets Stripe Terminal tidy up after itself as the app comes and goes
        TerminalApplicationDelegate.onCreate(this)
    }
}
