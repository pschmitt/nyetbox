package dev.pschmitt.nyetbox.data.repository

/** An implementation of [T] whose every method fails: for collaborators a test never reaches. */
internal inline fun <reified T : Any> unusedStub(): T =
    java.lang.reflect.Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) {
        _,
        method,
        _ ->
        error("unused: ${T::class.simpleName}.${method.name}")
    } as T
