package app.zoyi.scope.core

/**
 * A text for the screen, made where there is no screen: the id of a string resource and its arguments (a [Say] may be
 * one of them), or a [text] that is the same in every language. It gets its language only when shown.
 */
data class Say(val id: Int, val args: List<Any> = emptyList(), val text: String? = null) {
    override fun toString() = text ?: "text $id $args"
}

fun say(id: Int, vararg args: Any) = Say(id, args.asList())
fun plain(text: String) = Say(0, text = text)

/** An error whose reason is meant for the user. */
interface Said { val say: Say }

fun Throwable.said() = (this as? Said)?.say ?: plain(message ?: javaClass.simpleName)
