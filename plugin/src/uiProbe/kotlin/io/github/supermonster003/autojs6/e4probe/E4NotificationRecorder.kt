package io.github.supermonster003.autojs6.e4probe

import com.intellij.notification.Notification
import com.intellij.notification.Notifications

/** Records every notification shown in the IDE (title, content, type, actions) for the `notifications` op. */
class E4NotificationRecorder : Notifications {
    override fun notify(notification: Notification) {
        val entry = linkedMapOf<String, Any?>(
            "index" to 0,
            "group" to notification.groupId,
            "type" to notification.type.name,
            "title" to notification.title,
            "content" to notification.content,
            "actions" to notification.actions.map { it.templatePresentation.text },
            "time" to System.currentTimeMillis(),
        )
        synchronized(entries) {
            entry["index"] = entries.size + cleared
            entries.add(entry)
            objects.add(notification)
            if (objects.size > 300) objects.removeAt(0)
        }
    }

    companion object {
        private val entries = ArrayList<Map<String, Any?>>()
        private var cleared = 0
        private val objects = ArrayList<Notification>()

        /** The latest notification whose title or content contains [text]. */
        fun find(text: String): Notification? = synchronized(entries) { objects.lastOrNull { it.title.contains(text) || it.content.contains(text) } }

        fun snapshot(): List<Map<String, Any?>> = synchronized(entries) { ArrayList(entries) }

        fun clear() = synchronized(entries) {
            cleared += entries.size
            entries.clear()
        }
    }
}
