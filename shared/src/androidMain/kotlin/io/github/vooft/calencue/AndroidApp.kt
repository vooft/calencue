package io.github.vooft.calencue

import android.content.Context

/** Holds the application context for platform bindings. Set by the activity before Koin starts. */
object AndroidApp {
    lateinit var context: Context
        private set

    fun init(context: Context) {
        this.context = context.applicationContext
    }
}
