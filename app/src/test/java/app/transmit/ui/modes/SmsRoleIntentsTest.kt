package app.transmit.ui.modes

import android.app.Activity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Android stops showing the default-SMS-app dialog, Default apps opens instead. */
class SmsRoleIntentsTest {
    @Test
    fun anInstantRefusalMeansTheDialogDidNotShow() {
        assertTrue(SmsRoleIntents.dialogSkipped(Activity.RESULT_CANCELED, held = false, elapsedMs = 80))
        assertTrue(SmsRoleIntents.dialogSkipped(Activity.RESULT_CANCELED, held = false, elapsedMs = SmsRoleIntents.SKIPPED_WITHIN_MS - 1))
    }

    @Test
    fun aPersonsRefusalIsJustARefusal() {
        assertFalse(SmsRoleIntents.dialogSkipped(Activity.RESULT_CANCELED, held = false, elapsedMs = 2_500))
    }

    /** On a slow phone a skipped dialog can take longer than the rule allows: any refusal offers Settings. */
    @Test
    fun anyRefusalOffersSettings() {
        assertFalse(SmsRoleIntents.dialogSkipped(Activity.RESULT_CANCELED, held = false, elapsedMs = SmsRoleIntents.SKIPPED_WITHIN_MS + 300))
        assertTrue(SmsRoleIntents.offerSettings(held = false))
        assertFalse(SmsRoleIntents.offerSettings(held = true))
    }

    @Test
    fun anyGrantIsAGrant() {
        assertFalse(SmsRoleIntents.dialogSkipped(Activity.RESULT_OK, held = true, elapsedMs = 50))
        // Already the default (Android answers at once): nothing to open.
        assertFalse(SmsRoleIntents.dialogSkipped(Activity.RESULT_CANCELED, held = true, elapsedMs = 50))
    }
}
