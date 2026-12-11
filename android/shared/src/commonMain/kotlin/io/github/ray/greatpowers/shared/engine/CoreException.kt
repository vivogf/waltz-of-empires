package io.github.ray.greatpowers.shared.engine

/**
 * An error returned by the core. [code] is the part before the first `": "` of the core error
 * text (`unknown_game`, `bad_json`, `save`, `internal`, …); [detail] is the rest.
 */
class CoreException(
    val code: String,
    val detail: String,
    cause: Throwable? = null,
) : Exception(if (detail.isEmpty()) code else "$code: $detail", cause) {
    companion object {
        /** Splits a core error text such as `unknown_game: g9`. Text without a code gets code `internal`. */
        fun fromMessage(message: String?, cause: Throwable? = null): CoreException {
            val text = message.orEmpty()
            val sep = text.indexOf(": ")
            val code = if (sep > 0) text.substring(0, sep) else ""
            return if (code.isNotEmpty() && code.all { it.isLetterOrDigit() || it == '_' }) {
                CoreException(code, text.substring(sep + 2), cause)
            } else {
                CoreException("internal", text, cause)
            }
        }
    }
}
