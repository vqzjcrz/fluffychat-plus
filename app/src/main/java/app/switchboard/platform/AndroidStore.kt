package app.switchboard.platform

import android.content.Context
import android.content.SharedPreferences
import app.switchboard.core.KeyValueStore

/** [KeyValueStore] backed by the app's SharedPreferences ("switchboard"). */
class SharedPrefsStore(context: Context) : KeyValueStore {
    private val sp: SharedPreferences = context.getSharedPreferences("switchboard", Context.MODE_PRIVATE)
    override fun getString(key: String, def: String?): String? = sp.getString(key, def)
    override fun getBoolean(key: String, def: Boolean) = sp.getBoolean(key, def)
    override fun getInt(key: String, def: Int) = sp.getInt(key, def)
    override fun getFloat(key: String, def: Float) = sp.getFloat(key, def)
    override fun getLong(key: String, def: Long) = sp.getLong(key, def)
    override fun putString(key: String, value: String?) = sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    override fun putBoolean(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()
    override fun putInt(key: String, value: Int) = sp.edit().putInt(key, value).apply()
    override fun putFloat(key: String, value: Float) = sp.edit().putFloat(key, value).apply()
    override fun putLong(key: String, value: Long) = sp.edit().putLong(key, value).apply()
    override fun clear() = sp.edit().clear().apply()
}
