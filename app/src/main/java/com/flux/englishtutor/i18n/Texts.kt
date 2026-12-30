/*
 * WHAT: Gives every part of the app its interface texts in the chosen interface language.
 * HOW: Screens use stringResource; code without a screen (the session engine, the service,
 * importers) asks Texts. The application sets the resources once at start and again when the
 * interface language changes. Unit tests run without Android resources: there a text is its
 * resource number with the arguments, which is enough to compare two texts.
 */
package com.flux.englishtutor.i18n

import android.content.Context
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

object Texts {
    @Volatile
    private var resources: Resources? = null

    /** Called by the application with a context already switched to the interface language. */
    fun use(context: Context) {
        resources = context.resources
    }

    fun get(@StringRes id: Int, vararg args: Any): String {
        val res = resources ?: return placeholder(id, args)
        return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
    }

    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String {
        val res = resources ?: return placeholder(id, arrayOf(count, *args))
        return if (args.isEmpty()) res.getQuantityString(id, count, count) else res.getQuantityString(id, count, *args)
    }

    private fun placeholder(id: Int, args: Array<out Any>): String =
        if (args.isEmpty()) "@$id" else "@$id(${args.joinToString(",")})"
}
