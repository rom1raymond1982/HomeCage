package com.homecage.kiosk.protection

import android.service.notification.NotificationListenerService

/**
 * Required by Android to grant access to active media sessions.
 * The diagnostic screen only reads active session package names and playback states.
 */
class HomeyMediaNotificationListener : NotificationListenerService()
