//
//  AppDelegate.swift
//  paralino-ios
//
//  Created by Zelimir on 24.03.23.
//

import Foundation
import UIKit
import shared
import UserNotifications
import paralino_apple_core

class AppDelegate: NSObject, UIApplicationDelegate, ObservableObject, UNUserNotificationCenterDelegate {
    
    static internal var sharedInstance: AppDelegate!
    
    lazy var locationManager = LocationManager(setupManager: true)
    lazy var appRatingPresenter = AppRatingPresenter()
    
    lazy var coreAppManager: CoreAppManager = { KoinIOS.Instances.shared.coreAppManager }()
    lazy var pushProvider: PushSetupProvider = { KoinIOS.Instances.shared.pushProvider as! PushSetupProvider }()
    lazy var deviceApiProvider: IDeviceApiProvider = { KoinIOS.Instances.shared.deviceApiProvider }()
    
    lazy var notificationPermissionHandler = NotificationPermissionHandler(notificationStatusProvider: deviceApiProvider.notificationStatusProvider)
    lazy var locationPermissionHandler = LocationPermissionHandler(locationManager: locationManager, locationStatusProvider: deviceApiProvider.locationStatusProvider)
    
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey : Any]? = nil) -> Bool {
        
        locationManager.manager.delegate = locationManager
        
        KoinSetup.initKoin(locationManager: locationManager, appRatingPresenter: appRatingPresenter)
        
        Logr.i(tag:"delegate", message: "App start")
        
        UNUserNotificationCenter.current().delegate = self
        registerNotificationCategories()
        
        locationManager.startMonitoringAppState()
        SafetyManagerIOS.shared.start()
        coreAppManager.onAppStart()
        
        BackgroundRefresh.registerAppRefresh()
        BackgroundRefresh.registerNotificationsRefresh()
        BackgroundRefresh.scheduleAppRefresh()
        BackgroundRefresh.scheduleNotificationsRefresh()
        
        return true
    }
    
    func appInForeground() {
        coreAppManager.onAppActive()
        Logr.w(tag: "delegate", message: "Usage (\(DeviceUtil.getMemoryPrintString()))")
    }
    
    func appInBackground() {
        coreAppManager.onAppBackground()
    }
    
    func appInactive() {
        coreAppManager.onAppInactive()
    }
    
    func registerNotificationCategories() {
        let ack = UNNotificationAction(identifier: "SOS_ACK", title: "I'm responding", options: [])
        let sos = UNNotificationCategory(identifier: "SOS_ALERT", actions: [ack], intentIdentifiers: [], options: [])
        let imOk = UNNotificationAction(identifier: "SOS_IM_OK", title: "I'm OK", options: [])
        let sendNow = UNNotificationAction(identifier: "SOS_SEND_NOW", title: "Send SOS now", options: [.foreground])
        let countdown = UNNotificationCategory(
            identifier: "SOS_COUNTDOWN",
            actions: [imOk, sendNow],
            intentIdentifiers: [],
            options: [.customDismissAction]
        )
        UNUserNotificationCenter.current().setNotificationCategories([sos, countdown])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.list, .banner, .badge, .sound])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler completionHandler: @escaping () -> Void) {
        switch response.actionIdentifier {
        case "SOS_ACK":
            let info = response.notification.request.content.userInfo
            if let alertId = info["alertId"] as? String, !alertId.isEmpty {
                IOSSafety.shared.sendSosAck(
                    alertId: alertId,
                    memberUserId: info["memberUserId"] as? String,
                    groupId: info["groupId"] as? String
                )
            }
        case "SOS_IM_OK":
            SafetyManagerIOS.shared.cancelCountdown()
        case "SOS_SEND_NOW":
            SafetyManagerIOS.shared.escalateNow()
        default:
            break
        }
        completionHandler()
    }
    
    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        let token = deviceToken.map { String(format: "%.2hhx", $0) }.joined()
        
        Logr.v(tag: "push_notifications", message: "Got push token from system")
        
        shared.AppPrefs.companion.instance.pushTokenUnsynced = token
        pushProvider.syncPushTokenImpl()
    }
}
