package com.newseditor.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** ক্র্যাশের কারণ ফোনে সেভ করে রাখে, পরেরবার অ্যাপ খুললে দেখায় */
object CrashReport {
    private fun file(c: Context) = File(c.filesDir, "last_crash.txt")

    fun install(app: android.app.Application) {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sb = StringBuilder()
                sb.append("থ্রেড: ").append(t.name).append('\n')
                sb.append(android.util.Log.getStackTraceString(e).take(6000))
                file(app).writeText(sb.toString())
            }
            old?.uncaughtException(t, e)
        }
    }

    /** আগের ক্র্যাশ থাকলে লেখাটা ফেরত দেয় (একবারই)। জাভা ক্র্যাশ না থাকলে সিস্টেমের বন্ধ হওয়ার কারণ দেখে */
    fun consume(c: Context): String? {
        val f = file(c)
        if (f.exists()) {
            val s = runCatching { f.readText() }.getOrNull()
            f.delete()
            if (!s.isNullOrBlank()) return s
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val am = c.getSystemService(ActivityManager::class.java)
                val p = c.getSharedPreferences("news_editor", Context.MODE_PRIVATE)
                val seen = p.getLong("exit_seen", 0L)
                val info = am.getHistoricalProcessExitReasons(c.packageName, 0, 5).firstOrNull { it.timestamp > seen }
                if (info != null) {
                    p.edit().putLong("exit_seen", info.timestamp).apply()
                    val name = when (info.reason) {
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "নেটিভ ক্র্যাশ (C++ লাইব্রেরি, যেমন ভয়েস মডেল বা কোডেক)"
                        ApplicationExitInfo.REASON_LOW_MEMORY -> "মেমরি শেষ হয়ে সিস্টেম অ্যাপ বন্ধ করেছে"
                        ApplicationExitInfo.REASON_ANR -> "অ্যাপ সাড়া দেয়নি (ANR)"
                        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "অতিরিক্ত রিসোর্স ব্যবহার"
                        ApplicationExitInfo.REASON_SIGNALED -> "সিস্টেম সিগন্যালে বন্ধ"
                        ApplicationExitInfo.REASON_CRASH -> "জাভা ক্র্যাশ"
                        else -> null
                    }
                    if (name != null) return "$name\n${info.description ?: ""}\nমেমরি (RSS): ${info.rss / 1024} MB"
                }
            }
        }
        return null
    }
}

class NewsApp : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
    }
}

@Composable
fun CrashDialog() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(CrashReport.consume(ctx)) }
    val t = text ?: return
    AlertDialog(
        onDismissRequest = { text = null },
        title = { Text("আগেরবার অ্যাপ বন্ধ হয়েছিল") },
        text = {
            SelectionContainer {
                Text(t, fontSize = 11.sp, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", t))
            }) { Text("কপি") }
        },
        dismissButton = { TextButton(onClick = { text = null }) { Text("বন্ধ") } },
    )
}
