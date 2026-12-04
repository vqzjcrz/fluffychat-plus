package app.switchboard.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Where [Prefs] keeps its values: SharedPreferences on Android, a file on Linux. */
interface KeyValueStore {
    fun getString(key: String, def: String?): String?
    fun getBoolean(key: String, def: Boolean): Boolean
    fun getInt(key: String, def: Int): Int
    fun getFloat(key: String, def: Float): Float
    fun getLong(key: String, def: Long): Long
    fun putString(key: String, value: String?)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun putFloat(key: String, value: Float)
    fun putLong(key: String, value: Long)
    fun clear()
}

/** Settings kept on this device only. */
object Prefs {
    private lateinit var sp: KeyValueStore
    val ready: Boolean get() = ::sp.isInitialized

    fun init(store: KeyValueStore) {
        sp = store
        _theme.value = sp.getString(KEY_THEME, "mono") ?: "mono"
        _seedColor.value = sp.getInt(KEY_SEED, 0xFF6750A4.toInt())
        _fontScale.value = sp.getFloat(KEY_FONT_SCALE, 1f)
        _swipeToReplyLeft.value = sp.getBoolean(KEY_SWIPE_LEFT, false)
        _showReadReceipts.value = sp.getBoolean(KEY_RECEIPTS, true)
        _sendOnEnter.value = sp.getBoolean(KEY_ENTER, false)
        _hideStateEvents.value = sp.getBoolean(KEY_HIDE_STATE, true)
        _autoplayGifs.value = sp.getBoolean(KEY_GIFS, true)
        _linkPreviews.value = sp.getBoolean(KEY_PREVIEWS, true)
        _plainTextRooms.value = sp.getString(KEY_PLAIN_ROOMS, null).orEmpty().split('\n').filter { it.isNotBlank() }.toSet()
        _sendTyping.value = sp.getBoolean(KEY_TYPING, false)
        _publicReceipts.value = sp.getBoolean(KEY_RECEIPTS_OUT, false)
        _reelReactions.value = (sp.getString(KEY_REEL_REACTIONS, null) ?: DEFAULT_REEL_REACTIONS).split('|').filter { it.isNotBlank() }
        _reelReactionsOn.value = sp.getBoolean(KEY_REEL_REACTIONS_ON, true)
        _doubleTapReaction.value = sp.getString(KEY_DOUBLE_TAP, "\u2764\uFE0F") ?: ""
        _railLabels.value = sp.getBoolean(KEY_RAIL_LABELS, false)
    }

    private const val KEY_THEME = "theme_preset"
    private const val KEY_SEED = "seed_color"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_SWIPE_LEFT = "swipe_reply_left_to_right"
    private const val KEY_RECEIPTS = "show_read_receipts"
    private const val KEY_ENTER = "send_on_enter"
    private const val KEY_HIDE_STATE = "hide_state_events"
    private const val KEY_GIFS = "autoplay_gifs"
    private const val KEY_PREVIEWS = "link_previews"
    private const val KEY_TYPING = "send_typing"
    private const val KEY_RECEIPTS_OUT = "public_read_receipts"
    private const val KEY_REEL_REACTIONS = "reel_reactions"
    private const val KEY_REEL_REACTIONS_ON = "reel_reactions_on"
    private const val DEFAULT_REEL_REACTIONS = "\u2764\uFE0F|\uD83D\uDE02|\uD83D\uDE2E|\uD83D\uDD25"
    private const val KEY_DOUBLE_TAP = "double_tap_reaction"
    private const val KEY_RAIL_LABELS = "rail_labels"

    private val _theme = MutableStateFlow("mono")
    val theme: StateFlow<String> = _theme
    fun setTheme(id: String) { _theme.value = id; sp.putString(KEY_THEME, id) }

    private val _seedColor = MutableStateFlow(0xFF6750A4.toInt())
    val seedColor: StateFlow<Int> = _seedColor
    fun setSeedColor(c: Int) { _seedColor.value = c; sp.putInt(KEY_SEED, c) }

    private val _fontScale = MutableStateFlow(1f)
    val fontScale: StateFlow<Float> = _fontScale
    fun setFontScale(v: Float) { _fontScale.value = v; sp.putFloat(KEY_FONT_SCALE, v) }

    private val _swipeToReplyLeft = MutableStateFlow(false)
    /** True when swiping a message left-to-right replies (then the spaces panel swipe is off). */
    val swipeToReplyLeftToRight: StateFlow<Boolean> = _swipeToReplyLeft
    fun setSwipeToReplyLeftToRight(v: Boolean) { _swipeToReplyLeft.value = v; sp.putBoolean(KEY_SWIPE_LEFT, v) }

    private val _showReadReceipts = MutableStateFlow(true)
    val showReadReceipts: StateFlow<Boolean> = _showReadReceipts
    fun setShowReadReceipts(v: Boolean) { _showReadReceipts.value = v; sp.putBoolean(KEY_RECEIPTS, v) }

    private val _sendOnEnter = MutableStateFlow(false)
    val sendOnEnter: StateFlow<Boolean> = _sendOnEnter
    fun setSendOnEnter(v: Boolean) { _sendOnEnter.value = v; sp.putBoolean(KEY_ENTER, v) }

    private val _hideStateEvents = MutableStateFlow(true)
    val hideStateEvents: StateFlow<Boolean> = _hideStateEvents
    fun setHideStateEvents(v: Boolean) { _hideStateEvents.value = v; sp.putBoolean(KEY_HIDE_STATE, v) }

    private val _autoplayGifs = MutableStateFlow(true)
    val autoplayGifs: StateFlow<Boolean> = _autoplayGifs
    fun setAutoplayGifs(v: Boolean) { _autoplayGifs.value = v; sp.putBoolean(KEY_GIFS, v) }

    private val _linkPreviews = MutableStateFlow(true)
    val linkPreviews: StateFlow<Boolean> = _linkPreviews
    fun setLinkPreviews(v: Boolean) { _linkPreviews.value = v; sp.putBoolean(KEY_PREVIEWS, v) }

    private const val KEY_PLAIN_ROOMS = "plain_text_rooms"
    private val _plainTextRooms = MutableStateFlow<Set<String>>(emptySet())
    /** Chats where messages are sent exactly as typed (no Markdown formatting). */
    val plainTextRooms: StateFlow<Set<String>> = _plainTextRooms
    fun isPlainText(roomId: String) = roomId in _plainTextRooms.value
    fun setPlainText(roomId: String, plain: Boolean) {
        val v = if (plain) _plainTextRooms.value + roomId else _plainTextRooms.value - roomId
        _plainTextRooms.value = v
        sp.putString(KEY_PLAIN_ROOMS, v.joinToString("\n"))
    }

    /** Whether others (and bridged services) see when you're typing. Off by default. */
    private val _sendTyping = MutableStateFlow(false)
    val sendTyping: StateFlow<Boolean> = _sendTyping
    fun setSendTyping(v: Boolean) { _sendTyping.value = v; sp.putBoolean(KEY_TYPING, v) }

    /** Off: reading a chat sends a private receipt; others only see "read" once you send something. */
    private val _publicReceipts = MutableStateFlow(false)
    val publicReceipts: StateFlow<Boolean> = _publicReceipts
    fun setPublicReceipts(v: Boolean) { _publicReceipts.value = v; sp.putBoolean(KEY_RECEIPTS_OUT, v) }

    /** Quick reaction buttons shown beside reels (up to 4). */
    private val _reelReactions = MutableStateFlow(DEFAULT_REEL_REACTIONS.split('|'))
    val reelReactions: StateFlow<List<String>> = _reelReactions
    fun setReelReactions(v: List<String>) {
        val list = v.filter { it.isNotBlank() }.take(4)
        _reelReactions.value = list
        sp.putString(KEY_REEL_REACTIONS, list.joinToString("|"))
    }
    private val _reelReactionsOn = MutableStateFlow(true)
    val reelReactionsOn: StateFlow<Boolean> = _reelReactionsOn
    fun setReelReactionsOn(v: Boolean) { _reelReactionsOn.value = v; sp.putBoolean(KEY_REEL_REACTIONS_ON, v) }

    /** Emoji to react with when double-tapping a message; empty turns it off. */
    private val _doubleTapReaction = MutableStateFlow("\u2764\uFE0F")
    val doubleTapReaction: StateFlow<String> = _doubleTapReaction
    fun setDoubleTapReaction(v: String) { _doubleTapReaction.value = v; sp.putString(KEY_DOUBLE_TAP, v) }

    private val _railLabels = MutableStateFlow(false)
    val railLabels: StateFlow<Boolean> = _railLabels

    // --- simple values ---
    fun getString(key: String): String? = sp.getString(key, null)
    fun putString(key: String, value: String?) {
        sp.putString(key, value)
    }
    fun getBool(key: String, def: Boolean = false) = sp.getBoolean(key, def)
    fun putBool(key: String, v: Boolean) = sp.putBoolean(key, v)
    fun getLong(key: String, def: Long = 0) = sp.getLong(key, def)
    fun putLong(key: String, v: Long) = sp.putLong(key, v)

    /** The space that was open last (null = all chats). */
    var lastSpace: String?
        get() = sp.getString("last_space", null)
        set(v) = putString("last_space", v)

    /** A space to always open on start, instead of the last one. */
    var startSpace: String?
        get() = sp.getString("start_space", null)
        set(v) = putString("start_space", v)

    fun json(key: String): JSONObject = try {
        JSONObject(sp.getString(key, null) ?: "{}")
    } catch (_: Exception) { JSONObject() }

    fun putJson(key: String, o: JSONObject) = putString(key, o.toString())

    fun jsonArray(key: String): JSONArray = try {
        JSONArray(sp.getString(key, null) ?: "[]")
    } catch (_: Exception) { JSONArray() }

    fun putJsonArray(key: String, a: JSONArray) = putString(key, a.toString())

    fun clearAll() {
        val theme = _theme.value
        sp.clear()
        setTheme(theme)
    }
}
