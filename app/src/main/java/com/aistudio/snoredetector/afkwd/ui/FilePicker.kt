package com.aistudio.snoredetector.afkwd.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.aistudio.snoredetector.afkwd.R

/**
 * Android's file picker, for a file or a folder. Some phones have none, because somebody has removed it.
 *
 * @param onChosen gets null if nothing was chosen
 * @return opens it
 */
@Composable
fun <I> rememberFilePicker(contract: ActivityResultContract<I, Uri?>, onChosen: (Uri?) -> Unit): (I) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(contract, onChosen)
    return { input -> orToast(context, R.string.no_file_picker) { launcher.launch(input) } }
}

/** Opens another app, or says that there is none for it. */
fun openOrToast(context: Context, intent: Intent) = orToast(context, R.string.no_app_for_this) { context.startActivity(intent) }

private fun orToast(context: Context, @StringRes text: Int, open: () -> Unit) = try {
    open()
} catch (_: ActivityNotFoundException) {
    Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
