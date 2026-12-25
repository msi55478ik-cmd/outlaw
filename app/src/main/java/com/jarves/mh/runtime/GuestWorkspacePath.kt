package com.jarves.mh.runtime

/**
 * The guest paths [RuntimeInstaller.process] accepts as a project workspace (the folder PRoot binds and starts in):
 * `/workspace` or `/workspace/<slug>`. One rule, shared by the installer, the bench (one slug per task) and the test
 * double that enforces it, so a path the phone would refuse can never pass a test.
 */
object GuestWorkspacePath {
    const val ROOT = "/workspace"
    private val SLUG = Regex("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?")
    private val PATH = Regex("^/workspace/${SLUG.pattern}$")

    fun isValid(guestPath: String): Boolean = guestPath == ROOT || PATH.matches(guestPath)

    fun isValidSlug(slug: String): Boolean = SLUG.matches(slug)
}
