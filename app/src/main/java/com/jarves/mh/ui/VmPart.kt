package com.jarves.mh.ui

import android.app.Application
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope

/**
 * Base of the feature slices split out of [MainViewModel] (0.4 M14): gives a slice the same names the
 * view model's own code uses ([_state], [viewModelScope], [str], [getApplication]) so behaviour moved
 * verbatim reads the same; everything else is reached through [vm].
 */
@Suppress("PropertyName")
internal abstract class VmPart(protected val vm: MainViewModel) {
    protected val _state get() = vm._state
    protected val viewModelScope get() = vm.viewModelScope
    protected fun <T : Application> getApplication(): T = vm.getApplication()
    protected open fun str(@StringRes id: Int, vararg args: Any): String = vm.str(id, *args)
    protected open fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String = vm.plural(id, count, *args)
}
