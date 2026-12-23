package com.example.videoeditor

/** Ready-made living texts. Each one carries its own drawing and movement, made for the template alone. */
object Templates {
    class T(val name: String, val style: Int, val text: String = "متن شما")

    val all: List<T> by lazy {
        TextStyles.styles.withIndex().filter { it.value.live && TextStyles.listed(it.index) }.map { (i, look) -> T(look.name, i) }
    }
}
