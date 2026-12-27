//
//  PushNotificationHandlerIOS.swift
//  paralino-ios
//
//  Created by Zelimir on 05.04.23.
//

import Foundation
import shared
import UserNotifications

class PlaceNotificationPresenter: IPlaceActivityNotificationPresenter {
    override func showPushNotification(payload: IPushNotificationPresenter.Payload) {
        let content = payload.notificationContent()
    
        let request = UNNotificationRequest(identifier: "\(payload.notificationId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { (error : Error?) in }
    }
}

class GroupActivityNotificationPresenter: IGroupActivityNotificationPresenter {
    override func showPushNotification(payload: IPushNotificationPresenter.Payload) {
        let content = payload.notificationContent()
    
        let request = UNNotificationRequest(identifier: "\(payload.notificationId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { (error : Error?) in }
    }
}

class SosNotificationPresenter: ISosNotificationPresenter {
    override func showPushNotification(payload: IPushNotificationPresenter.Payload) {
        let content = payload.notificationContent()
        // Android twin: alarm channel, never grouped, bypasses DND.
        // iOS equivalent: time-sensitive interruption level, own thread.
        content.interruptionLevel = .timeSensitive
        content.threadIdentifier = "paralino_sos"

        let request = UNNotificationRequest(identifier: "\(payload.notificationId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { (error : Error?) in }
    }
}

class InfoNotificationPresenter: IInfoMessagesNotificationPresenter {
    override func showPushNotification(payload: IPushNotificationPresenter.Payload) {
        let content = payload.notificationContent()
    
        let request = UNNotificationRequest(identifier: "\(payload.notificationId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { (error : Error?) in }
    }
}
