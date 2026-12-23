package dev.voltlog.s25

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// All words on screen live in res/values*. To add a language: translate values/strings.xml into a new
// folder, then add the language here and in res/xml/languages.xml.
// Android itself keeps the choice, so it is the same one as in the system's app settings.
enum class Language(val tag: String, val own: String) {
    CHINESE("zh-CN","\u7b80\u4f53\u4e2d\u6587"), ENGLISH("en","English"), RUSSIAN("ru","Русский"),
    SPANISH("es","Español"), ARABIC("ar","العربية");
    companion object {
        private val manager get() = Words.app.getSystemService(LocaleManager::class.java)
        // null: follow the phone
        var current: Language?
            get() = runCatching { manager.applicationLocales }.getOrNull()?.takeUnless { it.isEmpty }?.get(0)
                ?.let { l -> entries.firstOrNull { it.tag.substringBefore('-') == l.language } }
            set(v) { manager.applicationLocales = v?.let { LocaleList.forLanguageTags(it.tag) } ?: LocaleList.getEmptyLocaleList() }
    }
}

@SuppressLint("StaticFieldLeak") // the application itself
object Words {
    lateinit var app: Context
    val locale: Locale get() = app.resources.configuration.locales[0]
    val rtl get() = app.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    // Whether this app is shown in the language of the phone itself.
    val likePhone get() = runCatching {
        app.getSystemService(LocaleManager::class.java).systemLocales[0].language == locale.language
    }.getOrDefault(true)
    // The words are written for a phone. Spanish and Arabic say "device" everywhere.
    internal fun fit(text: String) = if (app.resources.configuration.smallestScreenWidthDp < 600) text else when (locale.language) {
        "zh" -> text.replace("\u624b\u673a","\u5e73\u677f")
        "en" -> text.replace("phone","tablet").replace("Phone","Tablet")
        "ru" -> text.replace("телефон","планшет").replace("Телефон","Планшет")
        else -> text
    }
    fun everywhere(@StringRes id: Int): List<String> = (Language.entries.map { it.tag } + "es-US").map { tag ->
        val c = Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tag)) }
        app.createConfigurationContext(c).resources.getString(id)
    }
}

// Numbers go in as they are, so every language shows the same digits as the readings.
fun tr(@StringRes id: Int, vararg args: Any?): String =
    Words.fit(Words.app.resources.getString(id)).let { if (args.isEmpty()) it else numbers(String.format(Words.locale,it,*args)) }

// In Arabic "31.0 °C" would turn into "C° 31.0". A number stays together with its unit and sign.
private val measured = Regex("(?<![\\u2066\\d.])[-+−≈<]?\\d[\\d.,]*(?: ?(?:°C|°|%|mAh|mA|[VW]\\b))")
fun numbers(text: String) = if (Words.rtl) measured.replace(text) { "\u2066${it.value}\u2069" } else text

// Every text on the pages goes through here (this function wins over the one of material3).
@Composable
fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
         fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
         textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE) =
    androidx.compose.material3.Text(numbers(text),modifier,color,fontSize = fontSize,fontWeight = fontWeight,fontFamily = fontFamily,
        letterSpacing = letterSpacing,textAlign = textAlign,lineHeight = lineHeight,softWrap = softWrap,maxLines = maxLines)

// Values such as "37% → 100%" keep their order inside text that runs from right to left.
fun ltr(text: String) = if (Words.rtl) "\u2066$text\u2069" else text

// Curves and everything measured along them always run from left to right.
@Composable
fun TimeFlow(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr,content = content)

@Composable
fun Modifier.mirrored() = if (LocalLayoutDirection.current == LayoutDirection.Rtl) scale(-1f,1f) else this

@Composable
fun LanguagePage(app: VoltApp) {
    // The system restarts the pages with the new language right after the choice.
    val chosen = Language.current
    Page {
        Group {
            (listOf<Language?>(null) + Language.entries).forEachIndexed { i,l ->
                if (i > 0) RowDivider(false)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(selected = l == chosen,role = Role.RadioButton) { if (l != chosen) Language.current = l }
                    .padding(horizontal = 19.dp),verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = l == chosen,onClick = null)
                    Spacer(Modifier.width(14.dp))
                    Text(l?.own ?: tr(R.string.follow_system),fontSize = 17.sp,lineHeight = 24.sp)
                }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Hint(tr(R.string.language_note))
        }
    }
}
