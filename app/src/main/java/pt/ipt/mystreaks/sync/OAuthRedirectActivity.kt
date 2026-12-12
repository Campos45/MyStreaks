package pt.ipt.mystreaks.sync

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import pt.ipt.mystreaks.ui.main.MainActivity

/**
 * Captures `mystreaks://oauth-complete` from the Chrome Custom Tab after OAuth callback,
 * returning cleanly to the caller Activity (e.g. WelcomeAuthActivity or MainActivity)
 * without destroying the onboarding stack.
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val targetClass = returnActivityClass
        returnActivityClass = null

        val intent = if (targetClass != null && targetClass != MainActivity::class.java) {
            Intent(this, targetClass).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
            }
        }
        startActivity(intent)
        finish()
    }

    companion object {
        @Volatile
        var returnActivityClass: Class<out Activity>? = null
    }
}
