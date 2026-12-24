package dev.voltlog.s25

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Drawn with the same line as the settings wheel next to it.
internal val Bulb = ImageVector.Builder("Bulb",24.dp,24.dp,24f,24f).apply {
    path(stroke = SolidColor(Color.Black),strokeLineWidth = 1.9f,strokeLineCap = StrokeCap.Round,strokeLineJoin = StrokeJoin.Round) {
        moveTo(8.7f,14.8f)
        arcTo(6.4f,6.4f,0f,true,true,15.3f,14.8f)
        verticalLineTo(17.4f)
        horizontalLineTo(8.7f)
        close()
        moveTo(9.8f,20.9f)
        horizontalLineTo(14.2f)
    }
}.build()

// The name of the page a chapter talks about is also its button, so the words can never differ.
internal enum class Chapter(val icon: Symbol, val title: Int, val text: Int, val page: Screen?) {
    LEVEL(Symbol.BATTERY,R.string.guide_level,R.string.guide_level_text,null),
    CHARGING(Symbol.PLUG,R.string.guide_charging,R.string.guide_charging_text,null),
    DEVICES(Symbol.PODS,R.string.guide_devices,R.string.guide_devices_text,null),
    REVIEW(Symbol.HISTORY,R.string.guide_review,R.string.guide_review_text,Screen.HISTORY),
    HEALTH(Symbol.REPORT,R.string.guide_health,R.string.guide_health_text,Screen.HEALTH),
    ALERTS(Symbol.BELL,R.string.guide_alerts,R.string.guide_alerts_text,Screen.REMINDERS),
    STOPPED(Symbol.SHIELD,R.string.guide_stopped,R.string.guide_stopped_text,Screen.ACCESS),
    UPDATE(Symbol.UPDATE,R.string.guide_update,R.string.guide_update_text,Screen.UPDATE),
    MOVE(Symbol.SAVE,R.string.guide_move,R.string.guide_move_text,Screen.BACKUP)
}

// Larger letters than elsewhere: this page is for people who would otherwise have to ask someone.
@Composable
fun GuidePage(host: BatteryActivity) = Page {
    for (c in Chapter.entries) Group {
        Column(Modifier.fillMaxWidth().padding(19.dp),verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(c.icon,Modifier.size(34.dp))
                Spacer(Modifier.width(12.dp))
                Text(tr(c.title),Modifier.weight(1f).semantics { heading() },fontSize = 20.sp,lineHeight = 27.sp,fontWeight = FontWeight.Bold)
            }
            Text(tr(c.text),fontSize = 18.sp,lineHeight = 28.sp)
        }
        c.page?.let { page -> GroupAction(page.title) { host.show(page) } }
    }
}

// Long texts make a link that GitHub, or its sign-in page, does not accept.
internal const val MAX_FEEDBACK = 350

internal fun feedbackFacts(version: String) = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · Voltrise $version"

// Only fills in GitHub's own form. The user reads it there once more and sends it.
internal fun feedbackLink(text: String, version: String): String {
    val words = text.trim().take(MAX_FEEDBACK)
    val line = words.lineSequence().first()
    val title = if (line.length <= 30) line else line.take(30).trimEnd { it.isHighSurrogate() } + "…"
    return Uri.parse("https://github.com/zishuos-lab/Voltrise/issues/new").buildUpon()
        .appendQueryParameter("title",title).appendQueryParameter("body",words+"\n\n---\n"+feedbackFacts(version)).build().toString()
}

@Composable
fun FeedbackPage(host: BatteryActivity) {
    var text by rememberSaveable { mutableStateOf("") }
    val version = host.app.versionLabel()
    Page {
        Sheet {
            Title(tr(R.string.feedback_question))
            OutlinedTextField(text,{ text = it.take(MAX_FEEDBACK) },Modifier.fillMaxWidth().testTag("feedback"),minLines = 5,
                placeholder = { Text(tr(R.string.feedback_example),color = Dim) },
                supportingText = { Text("${text.length} / $MAX_FEEDBACK") })
            Hint(tr(R.string.feedback_adds,feedbackFacts(version)))
            Button(onClick = { host.browse(feedbackLink(text,version)) },enabled = text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(tr(R.string.feedback_send),fontSize = 17.sp,fontWeight = FontWeight.SemiBold)
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) { Hint(tr(R.string.feedback_note)) }
    }
}
