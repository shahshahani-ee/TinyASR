package app.tinyasr.notes

import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** Settings that are kept in memory. */
internal fun preferences(): SharedPreferences {
    val loader = SharedPreferences::class.java.classLoader
    val values = mutableMapOf<String, Any?>()
    lateinit var editor: SharedPreferences.Editor
    editor =
        Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
            if (method.name.startsWith("put")) values[args[0] as String] = args[1]
            if (method.returnType == SharedPreferences.Editor::class.java) editor else null
        } as SharedPreferences.Editor
    return Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        if (method.name == "edit") editor else values[args[0] as String] ?: args[1]
    } as SharedPreferences
}
