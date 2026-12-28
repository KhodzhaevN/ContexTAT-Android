package io.github.khodzhaevn.contextat.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Настройки. Экран видит изменения сразу. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun <T> pref(key: String, first: T, write: (android.content.SharedPreferences.Editor, T) -> Unit): ReadWriteProperty<Any?, T> =
        object : ReadWriteProperty<Any?, T> {
            var v by mutableStateOf(first)
            override fun getValue(thisRef: Any?, property: KProperty<*>) = v
            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { v = value; p.edit().also { write(it, value) }.apply() }
        }
    private fun str(k: String, d: String) = pref(k, p.getString(k, d) ?: d) { e, v -> e.putString(k, v) }
    private fun int(k: String, d: Int) = pref(k, p.getInt(k, d)) { e, v -> e.putInt(k, v) }
    private fun bool(k: String, d: Boolean) = pref(k, p.getBoolean(k, d)) { e, v -> e.putBoolean(k, v) }
    private fun long(k: String) = pref(k, p.getLong(k, 0L)) { e, v -> e.putLong(k, v) }

    var level by str("level", "B1")               // слова сложнее выделяются на снимке экрана
    var dailyNew by int("daily_new", 20)
    var autoSave by bool("auto_save", false)
    var autoSpeak by bool("auto_speak", false)
    var remind by bool("remind", true)
    var remindHour by int("remind_hour", 19)

    // обмен с компьютером
    var cloudUri by str("cloud_uri", "")
    var cloudName by str("cloud_name", "")
    var pcName by str("pc_name", "")
    var pcHosts by str("pc_hosts", "")            // адреса через запятую, удачный — первым
    var pcPort by int("pc_port", 47321)
    var pcKey by str("pc_key", "")
    var cloudAt by long("cloud_at")
    var pcAt by long("pc_at")
    var readerAt by long("reader_at")

    var bubbleX by int("bubble_x", -1)
    var bubbleY by int("bubble_y", -1)

    // обновление приложения
    var autoUpdate by bool("auto_update", true)
    var updateAt by long("update_at")             // когда последний раз спрашивали GitHub
    var updateKnown by str("update_known", "")    // самая новая версия, о которой знаем
    var updateTried by str("update_tried", "")    // какую версию и когда пробовали поставить сами
    var updateTriedAt by long("update_tried_at")
    var updateAsked by str("update_asked", "")    // о какой версии уже напомнили

    // живые субтитры: область и место панели — свои для книжного и альбомного положения
    var zonePort by str("zone_port", "")
    var zoneLand by str("zone_land", "")
    var panelPort by str("panel_port", "")
    var panelLand by str("panel_land", "")
    var liveTrain by bool("live_train", false)    // перевод скрыт, пока его не откроют
    var liveSize by int("live_size", 17)
    var liveHints by bool("live_hints", false)    // перевод над незнакомыми словами, перевод фразы — касанием
    var liveQuiz by bool("live_quiz", true)       // вопросы по словам, которые пора повторить
    var liveBack by int("live_back", 0)           // насколько прозрачна панель, 0…3
    var tips by int("tips", 0)                    // сколько раз показали подсказку про кнопку
}
