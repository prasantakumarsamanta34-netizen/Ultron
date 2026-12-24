package com.ultron.assistant

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import java.util.concurrent.CountDownLatch

/** Hands the photo/video the USER picked in the gallery back to [AutomationEngine]. */
object PickResult {
    @Volatile var latch: CountDownLatch? = null
    @Volatile var uri: Uri? = null
}

/** Transparent activity that opens the system gallery / photo picker so the user chooses the story media. */
class PickMediaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val video = intent.getBooleanExtra("video", false)
        val mime = if (video) "video/*" else "image/*"
        val i = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = mime }
        } else {
            Intent(Intent.ACTION_GET_CONTENT).apply { type = mime; addCategory(Intent.CATEGORY_OPENABLE) }
        }
        try {
            startActivityForResult(i, 77)
        } catch (_: Exception) {
            finishWith(null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        finishWith(if (resultCode == RESULT_OK) data?.data else null)
    }

    private fun finishWith(u: Uri?) {
        PickResult.uri = u
        PickResult.latch?.countDown()
        finish()
    }
}
