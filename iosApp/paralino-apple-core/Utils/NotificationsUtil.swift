//
//  NotificationsUtil.swift
//  paralino_apple_core
//
//  Created by Zelimir on 2024-10-08.
//

import Foundation
import UserNotifications
import shared

extension IPushNotificationPresenter.Payload {
    public func notificationContent() -> UNMutableNotificationContent {
        let content = UNMutableNotificationContent()
        
        let formattedDate = timeInfo ?? ""
        
        if let message = message {
            content.title = title
            content.subtitle = formattedDate
            content.body = message
        } else {
            content.title = "Whereabouts"
            content.subtitle = formattedDate
            content.body = title
        }
        
        content.threadIdentifier = self.notificationGroupId ?? "paralino"
        content.sound = UNNotificationSound.default

        if hasSosAckAction {
            content.categoryIdentifier = "SOS_ALERT"
            content.interruptionLevel = .timeSensitive
            var info: [AnyHashable: Any] = [:]
            if let alertId = sosAckAlertId { info["alertId"] = alertId }
            if let memberUserId = sosAckMemberUserId { info["memberUserId"] = memberUserId }
            if let groupId = sosAckGroupId { info["groupId"] = groupId }
            content.userInfo = info
        }
        
        return content
    }
}
