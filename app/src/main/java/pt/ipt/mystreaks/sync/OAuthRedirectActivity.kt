package pt.ipt.mystreaks.sync

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import pt.ipt.mystreaks.ui.main.MainActivity

/**
 * Captures `mystreaks://oauth-complete` from the Chrome Custom Tab after OAuth callback,
 * clearing the Custom Tab off the task stack and returning directly to SettingsFragment.
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
        }
        startActivity(intent)
        finish()
    }
}
