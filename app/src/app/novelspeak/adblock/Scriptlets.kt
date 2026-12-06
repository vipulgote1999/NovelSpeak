package app.novelspeak.adblock

/**
 * A deliberately small but practical scriptlet library. uBO ships hundreds; these are the ones
 * that matter for popup/anti-adblock patterns common on serialized-novel sites. Every generated
 * script is self-contained, wrapped in try/catch, and injected through
 * `evaluateJavascript`/`new Function`, so page CSP cannot block it.
 *
 * Behaviour was studied in uBO's `js/resources/scriptlets.js` (GPL-3.0); the JavaScript here is
 * written independently and only reimplements the documented argument shapes.
 */
object Scriptlets {

    /** Stable key used to match `#@#+js(...)` exceptions. */
    fun key(name: String?, args: Array<String>?): String =
        (name ?: "") + "\u0000" + (args?.joinToString("\u0000") ?: "")

    fun render(name: String?, args: Array<String>?): String? {
        if (name == null) return null
        // Trusted scriptlets can rewrite page state arbitrarily; keep them off until there is a
        // dedicated review path. Unknown names fail closed.
        if (name.startsWith("trusted-") && name != "trusted-set-constant") return null
        val a = args ?: emptyArray()
        return when (name) {
            "set-constant", "trusted-set-constant" -> setConstant(a)
            "abort-on-property-read" -> abortOnProperty(a, read = true)
            "abort-on-property-write" -> abortOnProperty(a, read = false)
            "noeval" -> "(function(){try{window.eval=function(){throw new Error('noeval')}}catch(e){}})();"
            "nowebworker" -> "(function(){try{window.Worker=function(){return{postMessage:function(){},terminate:function(){},addEventListener:function(){},removeEventListener:function(){}}}}catch(e){}})();"
            "prevent-settimeout", "no-settimeout-if" -> preventTimer(a, "setTimeout")
            "prevent-setinterval", "no-setinterval-if" -> preventTimer(a, "setInterval")
            "no-requestanimationframe-if" -> preventAnimationFrame(a)
            "json-prune" -> jsonPrune(a)
            "prevent-fetch" -> preventFetch(a)
            "prevent-xhr" -> preventXhr(a)
            "prevent-addeventlistener" -> preventAddEventListener(a)
            "set-cookie" -> setCookie(a)
            "remove-cookie" -> removeCookie(a)
            "set-local-storage-item" -> storageItem(a, "localStorage")
            "set-session-storage-item" -> storageItem(a, "sessionStorage")
            "prevent-dialog" -> preventDialog(a)
            else -> null
        }
    }

    private fun setConstant(args: Array<String>): String? {
        if (args.size < 2) return null
        val path = safePath(args[0]) ?: return null
        val value = jsValue(args[1]) ?: return null
        val pathJs = path.joinToString(",") { jsString(it) }
        return "(function(){try{var p=[$pathJs],o=window;for(var i=0;i<p.length-1;i++){o=o[p[i]]=o[p[i]]||{};}o[p[p.length-1]]=$value;}catch(e){}})();"
    }

    private fun abortOnProperty(args: Array<String>, read: Boolean): String? {
        if (args.isEmpty()) return null
        val path = safePath(args[0]) ?: return null
        val pathJs = path.joinToString(",") { jsString(it) }
        val body = if (read) {
            "get:function(){throw new ReferenceError('aborted')}"
        } else {
            "set:function(){throw new ReferenceError('aborted')}"
        }
        return "(function(){try{var p=[$pathJs],o=window;for(var i=0;i<p.length-1;i++){o=o[p[i]]=o[p[i]]||{};}Object.defineProperty(o,p[p.length-1],{$body,configurable:true});}catch(e){}})();"
    }

    private fun preventTimer(args: Array<String>, fn: String): String? {
        if (args.isEmpty()) return null
        val test = testExpression("String(h)", args[0]) ?: return null
        return "(function(){try{var f=window.$fn;if(!f)return;window.$fn=function(h){try{if($test)return 0}catch(e){}return f.apply(window,arguments)}}catch(e){}})();"
    }

    private fun preventAnimationFrame(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val test = testExpression("String(cb)", args[0]) ?: return null
        return "(function(){try{var f=window.requestAnimationFrame;if(!f)return;window.requestAnimationFrame=function(cb){try{if($test)return 0}catch(e){}return f.apply(window,arguments)}}catch(e){}})();"
    }

    private fun jsonPrune(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val keys = ArrayList<String>()
        for (raw in args) {
            val clean = stripOuterQuotes(raw.trim())
            if (clean.isEmpty()) continue
            val last = clean.substringAfterLast('.').substringAfterLast('/')
            if (last.isEmpty()) continue
            keys.add(last)
            if (keys.size >= 32) break
        }
        if (keys.isEmpty()) return null
        val keyJs = keys.joinToString(",") { jsString(it) }
        return "(function(){try{var ks=[$keyJs],orig=JSON.parse;" +
            "JSON.parse=function(s){var o=orig.apply(this,arguments);try{prune(o,0)}catch(e){}return o};" +
            "function prune(o,d){if(!o||typeof o!=='object'||d>8)return;" +
            "for(var k in o){try{var drop=false;for(var i=0;i<ks.length;i++){if(ks[i]==='*'||ks[i]===k){drop=true;break;}}" +
            "if(drop){try{delete o[k]}catch(e){}}else{var v=o[k];if(v&&typeof v==='object')prune(v,d+1);}}catch(e){}}}" +
            "}catch(e){}})();"
    }

    private fun preventFetch(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val test = testExpression("u", args[0]) ?: return null
        return "(function(){try{var orig=window.fetch;if(!orig)return;" +
            "window.fetch=function(input,init){try{var u=typeof input==='string'?input:(input&&input.url)||'';" +
            "if($test)return Promise.resolve(new Response('',{status:200,headers:{'Content-Type':'text/plain'}}));}" +
            "catch(e){}return orig.apply(this,arguments)};}catch(e){}})();"
    }

    private fun preventXhr(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val test = testExpression("u", args[0]) ?: return null
        return "(function(){try{var P=XMLHttpRequest.prototype,o=P.open,s=P.send;if(!o||!s)return;" +
            "P.open=function(m,u){try{this.__nsBlock=($test)}catch(e){this.__nsBlock=false}return o.apply(this,arguments)};" +
            "P.send=function(){if(this.__nsBlock){try{this.abort()}catch(e){}return}return s.apply(this,arguments)};" +
            "}catch(e){}})();"
    }

    private fun preventAddEventListener(args: Array<String>): String? {
        val type = stripOuterQuotes(args.getOrNull(0).orEmpty())
        val needle = args.getOrNull(1)
        val typeTest = if (type.isEmpty()) "true" else "type===${jsString(type)}"
        val listenerTest = if (needle.isNullOrEmpty()) "true" else {
            testExpression("String(listener)", needle) ?: return null
        }
        return "(function(){try{var P=EventTarget.prototype,o=P.addEventListener;if(!o)return;" +
            "P.addEventListener=function(type,listener,opts){try{if(($typeTest)&&($listenerTest))return;}" +
            "catch(e){}return o.apply(this,arguments)};}catch(e){}})();"
    }

    private fun setCookie(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val name = stripOuterQuotes(args[0])
        if (name.isEmpty()) return null
        val value = stripOuterQuotes(args.getOrElse(1) { "" })
        return "try{document.cookie=" + jsString("$name=$value; path=/") + "}catch(e){}"
    }

    private fun removeCookie(args: Array<String>): String? {
        if (args.isEmpty()) return null
        val name = stripOuterQuotes(args[0])
        if (name.isEmpty()) return null
        return "try{document.cookie=" + jsString("$name=; Max-Age=0; path=/") + "}catch(e){}"
    }

    private fun storageItem(args: Array<String>, storage: String): String? {
        if (args.isEmpty()) return null
        val key = stripOuterQuotes(args[0])
        if (key.isEmpty()) return null
        val value = stripOuterQuotes(args.getOrElse(1) { "" })
        return if (value == "-") {
            "try{window.$storage.removeItem(" + jsString(key) + ")}catch(e){}"
        } else {
            "try{window.$storage.setItem(" + jsString(key) + "," + jsString(value) + ")}catch(e){}"
        }
    }

    private fun preventDialog(args: Array<String>): String? {
        val needle = args.firstOrNull().orEmpty()
        val test = if (needle.isEmpty()) "true" else {
            testExpression("String(m)", needle) ?: return null
        }
        return "(function(){try{var a=window.alert,c=window.confirm,p=window.prompt;" +
            "window.alert=function(m){try{if($test)return}catch(e){}return a.apply(window,arguments)};" +
            "window.confirm=function(m){try{if($test)return false}catch(e){}return c.apply(window,arguments)};" +
            "window.prompt=function(m){try{if($test)return null}catch(e){}return p.apply(window,arguments)};" +
            "}catch(e){}})();"
    }

    /**
     * Builds a JS boolean expression for a uBO needle. A `/regex/flags` value becomes a RegExp;
     * anything else is a case-insensitive substring match.
     */
    private fun testExpression(valueVar: String, raw: String): String? {
        val needle = stripOuterQuotes(raw.trim())
        if (needle.isEmpty()) return "true"
        if (needle.length >= 2 && needle.startsWith("/") && needle.lastIndexOf('/') > 0) {
            val last = needle.lastIndexOf('/')
            val source = needle.substring(1, last)
            val flags = needle.substring(last + 1).filter { it in "imsuy" }
            if (source.isEmpty()) return "true"
            return "new RegExp(${jsString(source)},${jsString(flags)}).test($valueVar)"
        }
        return "String($valueVar).toLowerCase().indexOf(" + jsString(needle.lowercase()) + ")>=0"
    }

    private fun stripOuterQuotes(s: String): String {
        val t = s.trim()
        if (t.length >= 2) {
            val c = t[0]
            if ((c == '"' || c == '\'') && t[t.length - 1] == c) return t.substring(1, t.length - 1)
        }
        return t
    }

    private fun safePath(raw: String): List<String>? {
        if (raw.isEmpty() || raw.length > 160) return null
        val parts = raw.split('.')
        if (parts.size > 12) return null
        for (p in parts) {
            if (p.isEmpty() || p.length > 64) return null
            for (c in p) {
                if (!(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$')) return null
            }
        }
        return parts
    }

    /** Returns a JS literal for the uBO set-constant value vocabulary. */
    private fun jsValue(raw: String): String? {
        val v = raw.trim()
        if (v.isEmpty() || v.length > 160) return null
        return when (v) {
            "true", "false", "null", "undefined" -> v
            "noopFunc" -> "function(){}"
            "emptyArr" -> "[]"
            "emptyObj" -> "{}"
            "trueFunc" -> "function(){return true}"
            "falseFunc" -> "function(){return false}"
            "noopCallbackFunc" -> "function(){}"
            else -> {
                val numeric = v.toDoubleOrNull()
                if (numeric != null) v else jsString(stripOuterQuotes(v))
            }
        }
    }

    fun jsString(s: String): String {
        val sb = StringBuilder(s.length + 8)
        sb.append('"')
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '<' -> sb.append("\\u003c")
                '>' -> sb.append("\\u003e")
                '&' -> sb.append("\\u0026")
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
