package com.ultron.assistant

/**
 * Settings for Instagram / Facebook story posting.
 *
 * FACEBOOK_APP_ID: a Facebook App ID from developers.facebook.com (free, no review needed for story sharing).
 *  - Instagram: passed as "source_application" to the official ADD_TO_STORY intent.
 *  - Facebook : REQUIRED for the official ADD_TO_STORY intent (com.facebook.stories.ADD_TO_STORY).
 * Leave it blank to use the normal Android share sheet of each app instead; the flow still works, but
 * relies more on the app's own screen labels.
 */
object SocialConfig {
    const val FACEBOOK_APP_ID = ""
}
