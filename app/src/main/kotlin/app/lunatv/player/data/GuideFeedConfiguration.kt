package app.lunatv.player.data

internal class GuideFeedConfiguration(
    val manual: List<String>?, val legacy: String,
    val header: List<String>, val effective: List<String>
) {
    override fun toString() = "GuideFeedConfiguration(redacted)"
}
