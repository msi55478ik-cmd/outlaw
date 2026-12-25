package com.jarves.mh.ui

/**
 * OUTLAW 0.2.2 A3-2. A file the person attached is copied to `.outlaw/attachments/<chat>/` in the workspace; when the
 * agent names it back (`![photo](file:///workspace/p/.outlaw/attachments/c/photo.jpg)`), the answer must not draw the
 * person's own picture as if the agent had sent it. The media planner already skipped it in project chats; the answer's
 * own image block now skips it everywhere (agents' chats included).
 */
object AttachmentEcho {
    fun isOwnAttachment(src: String): Boolean {
        val p = com.jarves.mh.ui.obsidian.ChatMediaB2.plainPath(src).replace('\\', '/')
        val dir = com.jarves.mh.ui.obsidian.ChatMediaB2.ATTACH_DIR
        return p.startsWith("$dir/") || p.contains("/$dir/")
    }
}
