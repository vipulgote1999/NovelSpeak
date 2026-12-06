package app.novelspeak.adblock

import java.util.regex.Pattern

/**
 * A `$removeparam=` filter. The [matcher] carries the URL pattern, domain/type/third-party
 * options; this object only decides which query parameter is removed.
 *
 * WebView cannot rewrite a request URL in `shouldInterceptRequest`, so the engine applies these
 * filters to document/navigation URLs (address bar, link clicks and main-frame redirects) and to
 * the native link cleaner. Subresource URLs are left untouched.
 */
class RemoveParamFilter(
    @JvmField val raw: String,
    @JvmField val matcher: NetworkFilter,
    /** Exact parameter name, regex source, or null for "all parameters". */
    @JvmField val param: String?,
    @JvmField val isRegex: Boolean,
    /** uBO `~param`: remove every parameter except [param]. */
    @JvmField val invert: Boolean,
    @JvmField val isException: Boolean,
    @JvmField val matchCase: Boolean
) {
    @Volatile
    @JvmField
    var regex: Pattern? = null

    fun compiledRegex(): Pattern? {
        if (!isRegex) return null
        var p = regex
        if (p == null) {
            try {
                p = Pattern.compile(
                    param ?: "",
                    if (matchCase) 0 else Pattern.CASE_INSENSITIVE
                )
            } catch (t: Throwable) {
                return null
            }
            regex = p
        }
        return p
    }
}
