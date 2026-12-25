package com.jarves.mh.ui.myagents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jarves.mh.outlaw.agents.AgentShare
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.io.File

/** 0.2.0 Z5: sharing an agent as a file, and adding the agent when such a file is opened or shared to Outlaw. */
object AgentShareIntake {
    /** The share sheet for [agent] (its .outlawagent file in the cache, read-only to the receiving app). */
    fun share(context: Context, agent: PersonalAgent) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, AgentShare.fileName(agent))
        f.writeText(AgentShare.encode(agent))
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).setType(AgentShare.MIME).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, agent.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The file this intent carries when it is an agent file (VIEW of the agent type, or a .outlawagent sent here). */
    fun agentUri(context: Context, intent: Intent?): Uri? {
        intent ?: return null
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)
            else -> null
        } ?: return null
        if (intent.type == AgentShare.MIME) return uri
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment
        return uri.takeIf { name?.endsWith("." + AgentShare.EXT, ignoreCase = true) == true }
    }

    /** Reads the file (64 KB at most) and adds the agent; its name, or null when the file is not an agent. */
    fun import(context: Context, uri: Uri): String? {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                while (out.size() <= 64 * 1024) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                out.toString("UTF-8")
            }
        }.getOrNull() ?: return null
        val store = agentStore(context.filesDir)
        val shared = AgentShare.decode(text, store.all().map { it.name }.toSet()) ?: return null
        val made = store.create(shared.name, shared.role, com.jarves.mh.outlaw.agents.AgentGlyph.BOT, com.jarves.mh.outlaw.agents.AgentHue.INDIGO)
        // Its own id, date and Cerveau; everything else as shared (never a secret: the file carries none).
        store.update(made.id) { shared.copy(id = it.id, createdAt = it.createdAt, brain = it.brain) }
        return made.name
    }
}
