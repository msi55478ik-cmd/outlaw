package com.jarves.mh.ui

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * FL4 R4-M5: the owner of [MainViewModel] is the application, not the activity.
 *
 * A turn's stream collection, its after-snapshot (what makes "Défaire" possible), the Valider watchdog, the
 * approval broker and the Linux upgrade all run in the view model's scope. With an activity-owned view model,
 * swiping Outlaw out of Recents cleared it while the foreground service kept agy alive, so the run went on with
 * nobody recording it. Here the view model lives in an application-wide store: the activity only observes it,
 * and finishing the activity clears it only when no work is live (as before). While work is live it stays,
 * and a reopened activity gets the same instance with the run still attached. Process death still clears
 * everything; [com.jarves.mh.session.AppRestore] covers that.
 */
internal object AppViewModels : ViewModelStoreOwner {
    private var store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store

    /** True while an activity shows the view model. */
    @Volatile var attached: Boolean = false
        private set

    fun main(app: Application): MainViewModel {
        attached = true
        return ViewModelProvider(this, factory(app))[MainViewModel::class.java]
    }

    /**
     * H6a: the view model without an activity (a START_STICKY restart recovered a chat turn): it resumes the run in its
     * chat; [attached] stays false, so a later idle clears it as before.
     */
    fun mainInBackground(app: Application): MainViewModel =
        ViewModelProvider(this, factory(app))[MainViewModel::class.java]

    /**
     * The activity is gone for good (finishing, not a rotation or a language change). [liveWork]: a turn, its
     * after-snapshot, or the Linux upgrade still runs. Returns true when the view model was cleared.
     */
    fun activityFinished(liveWork: Boolean): Boolean {
        attached = false
        if (liveWork) return false
        store.clear()
        store = ViewModelStore()
        return true
    }

    /**
     * H6a2: a factory bound to THIS application. AndroidViewModelFactory.getInstance caches the first Application it
     * ever saw for the whole process: one process has one Application, but a JVM running many Robolectric tests has
     * one per test, and a view model built on a previous test's Application wrote its transcript to that test's files.
     */
    private fun factory(app: Application) = ViewModelProvider.AndroidViewModelFactory(app)

    /** Tests: a fresh store. */
    internal fun resetForTest() {
        store.clear()
        store = ViewModelStore()
        attached = false
    }
}
