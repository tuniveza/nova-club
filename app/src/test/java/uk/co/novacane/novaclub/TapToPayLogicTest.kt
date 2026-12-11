package uk.co.novacane.novaclub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Tap to Pay's plain logic: reading amounts, writing them, and which mode a build is in
class TapToPayLogicTest {
    @Test
    fun readsAmountsInPounds() {
        assertEquals(2500, parsePence("25"))
        assertEquals(2550, parsePence("25.5"))
        assertEquals(2550, parsePence("£25.50"))
        assertEquals(150000, parsePence("1,500"))
        assertEquals(50, parsePence(" 0.50 "))
    }

    @Test
    fun refusesWhatTapToPayCantTake() {
        assertNull(parsePence("0.49"))          // under Stripe's 50p
        assertNull(parsePence("2000.01"))       // over £2,000: that's the Invoicer's job
        assertNull(parsePence("25.505"))        // more than pence
        assertNull(parsePence("-5"))
        assertNull(parsePence("twenty"))
        assertNull(parsePence(""))
    }

    @Test
    fun writesAmounts() {
        assertEquals("£25.00", poundsText(2500))
        assertEquals("£0.50", poundsText(50))
        assertEquals("£1234.05", poundsText(123405))
    }

    @Test
    fun onlyAReleaseBuildWithTheStudioKeyTakesRealMoney() {
        assertEquals(PayMode.TEST, tapToPayMode(debug = true, studioKey = ""))
        assertEquals(PayMode.TEST, tapToPayMode(debug = true, studioKey = "studio-key"))
        assertEquals(PayMode.TEST, tapToPayMode(debug = false, studioKey = ""))
        assertEquals(PayMode.LIVE, tapToPayMode(debug = false, studioKey = "studio-key"))
        if (BuildConfig.DEBUG) assertEquals(PayMode.TEST, TAP_TO_PAY_MODE)
    }

    @Test
    fun theFullTestCoversAPaymentADeclineAndAQrCode() {
        assertEquals(10, FULL_TEST_STEPS.size)
        assert(FULL_TEST_STEPS.any { "declines" in it })
        assert(FULL_TEST_STEPS.any { "QR" in it })
    }
}
