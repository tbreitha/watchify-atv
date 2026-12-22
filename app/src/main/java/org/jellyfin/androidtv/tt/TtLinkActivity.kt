package org.jellyfin.androidtv.tt

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Tuner-Tags: Startlink `watchify://sender/<Name>` – z. B. von Home Assistant (Android-TV-Fernbedienung,
 * remote.turn_on mit activity) für den Alexa-Skill: Watchify nach vorne holen und auf den Sender schalten.
 * Der Play-Store-Weg (market://launch) startet nur Apps aus dem Play Store, Watchify ist selbst installiert.
 */
class TtLinkActivity : Activity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		intent?.data?.let { TtVoiceCommand.link(this, it) }
		val launch = packageManager.getLeanbackLaunchIntentForPackage(packageName)
			?: packageManager.getLaunchIntentForPackage(packageName)
		launch?.let {
			it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
			startActivity(it)
		}
		finish()
	}
}
