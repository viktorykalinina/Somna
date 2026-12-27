package app.somna.sharing

/** The fragment stays in the browser. A file ID is only a hint for Google Picker,
 * never a grant. Do not follow a pasted URL or pass its query to another activity. */
internal object InviteLink {
    private const val ROOT = "https://viktorykalinina.github.io/Somna/"
    private val id = Regex("[A-Za-z0-9_-]{1,256}")
    private val drive = Regex("""https://drive\.google\.com/file/d/([A-Za-z0-9_-]{1,256})(?:/(?:view|edit)?)?""")

    fun url(fileId: String): String {
        require(id.matches(fileId))
        return ROOT + "invite/#" + fileId
    }

    fun parse(input: String): String? {
        if (input.length !in 1..2048) return null
        val s = input.trim()
        if (s.any { it.isWhitespace() || it.isISOControl() }) return null
        for (prefix in listOf(ROOT + "invite/#", ROOT + "en/invite/#", "somna://invite/")) {
            if (s.startsWith(prefix)) return s.removePrefix(prefix).takeIf(id::matches)
        }
        if (id.matches(s)) return s
        val path = s.substringBefore('?')
        val params = s.substringAfter('?', "").split('&').filter { it.startsWith("id=") }
        return if (path == "https://drive.google.com/open") {
            params.singleOrNull()?.removePrefix("id=")?.takeIf(id::matches)
        } else if (params.isEmpty()) drive.matchEntire(path)?.groupValues?.get(1) else null
    }
}
