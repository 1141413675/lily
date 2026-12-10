package dev.lily.app.wellbeing

import android.content.Context
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/** SharedPreferences XML 里的一格值。类型必须保留，否则读回来会变成另一种设置。 */
internal sealed interface PrefValue {
    data class Str(val value: String?) : PrefValue
    data class Flag(val value: Boolean) : PrefValue
    data class IntValue(val value: Int) : PrefValue
    data class LongValue(val value: Long) : PrefValue
    data class FloatValue(val value: Float) : PrefValue
    data class StringSet(val value: Set<String>) : PrefValue
}

/** 把解析出来的偏好写回 SharedPreferences；测试里换成内存实现。 */
internal interface PrefSink {
    /** 整份替换 [name]：先清空再写入 [values]。 */
    fun replace(name: String, values: Map<String, PrefValue>): Boolean
}

internal object SharedPrefsXml {

    /** `settings.xml` → `settings`。 */
    fun prefName(fileName: String): String? {
        if (!fileName.endsWith(".xml", ignoreCase = true)) return null
        val name = fileName.dropLast(4)
        if (name.isBlank() || name.contains('/') || name.contains('\\')) return null
        if (!SAFE_NAME.matches(name)) return null
        return name
    }

    fun parse(input: InputStream): Map<String, PrefValue> {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val handler = Handler()
        factory.newSAXParser().parse(input, handler)
        return handler.values
    }

    fun parse(file: File): Map<String, PrefValue> = file.inputStream().use { parse(it) }

    /**
     * 只接受应用自己写过、且不是加密凭据的偏好文件。
     *
     * `settings-secrets` 是 EncryptedSharedPreferences：密文和旧安装的 Keystore 绑定，
     * 卸载后即使把 XML 拷回来也解不开；直接覆盖还会让应用读出一堆乱码。
     * 这些键只能由用户在设置里重新填写。
     */
    fun isImportable(name: String): Boolean =
        name.isNotBlank() && name != SECRET_PREFS && SAFE_NAME.matches(name)

    private const val SECRET_PREFS = "settings-secrets"
    private val SAFE_NAME = Regex("[A-Za-z0-9._-]{1,80}")

    private class Handler : DefaultHandler() {
        val values = linkedMapOf<String, PrefValue>()
        private var currentKey: String? = null
        private val text = StringBuilder()
        private var insideSet = false
        private var setKey: String? = null
        private var setValues: MutableSet<String>? = null

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = (qName ?: localName ?: "").lowercase(Locale.US)
            val name = attributes?.getValue("name")
            when (tag) {
                "string" -> {
                    if (insideSet) {
                        text.setLength(0)
                    } else if (name != null) {
                        currentKey = name
                        text.setLength(0)
                    }
                }

                "null" -> if (name != null) values[name] = PrefValue.Str(null)

                "int" -> if (name != null) {
                    attributes.getValue("value")?.toIntOrNull()?.let { values[name] = PrefValue.IntValue(it) }
                }

                "long" -> if (name != null) {
                    attributes.getValue("value")?.toLongOrNull()?.let { values[name] = PrefValue.LongValue(it) }
                }

                "float" -> if (name != null) {
                    attributes.getValue("value")?.toFloatOrNull()?.let { values[name] = PrefValue.FloatValue(it) }
                }

                "boolean" -> if (name != null) {
                    attributes.getValue("value")?.toBooleanStrictOrNull()
                        ?.let { values[name] = PrefValue.Flag(it) }
                }

                "set" -> if (name != null) {
                    insideSet = true
                    setKey = name
                    setValues = linkedSetOf()
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (currentKey != null || insideSet) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = (qName ?: localName ?: "").lowercase(Locale.US)
            when (tag) {
                "string" -> {
                    if (insideSet) {
                        setValues?.add(text.toString())
                        text.setLength(0)
                    } else {
                        currentKey?.let { values[it] = PrefValue.Str(text.toString()) }
                        currentKey = null
                        text.setLength(0)
                    }
                }

                "set" -> {
                    insideSet = false
                    val key = setKey
                    val collected = setValues
                    if (key != null && collected != null) values[key] = PrefValue.StringSet(collected)
                    setKey = null
                    setValues = null
                }
            }
        }
    }
}

internal class AndroidPrefSink(private val context: Context) : PrefSink {

    override fun replace(name: String, values: Map<String, PrefValue>): Boolean = runCatching {
        val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is PrefValue.Str -> editor.putString(key, value.value)
                is PrefValue.Flag -> editor.putBoolean(key, value.value)
                is PrefValue.IntValue -> editor.putInt(key, value.value)
                is PrefValue.LongValue -> editor.putLong(key, value.value)
                is PrefValue.FloatValue -> editor.putFloat(key, value.value)
                is PrefValue.StringSet -> editor.putStringSet(key, value.value)
            }
        }
        editor.commit()
    }.getOrDefault(false)
}
