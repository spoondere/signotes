package app.signotes.android

import android.app.Application
import android.content.Context
import android.os.Build
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Only job: on Boox tablets, open the hidden Android APIs the Onyx pen SDK uses, before any of
 * its classes load (milestone 13). It has to happen this early, or the SDK's classes fail for the
 * rest of the run. Other devices skip it.
 */
class SignotesApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (Build.MANUFACTURER.equals("ONYX", ignoreCase = true) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { HiddenApiBypass.addHiddenApiExemptions("") } catch (_: Throwable) { }
        }
    }
}
