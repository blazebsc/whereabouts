//
//  SubscriptionsScreen.swift
//  paralino-ios
//
//  Created by Zelimir on 2024-10-03.
//

import SwiftUI
import UIKit
import shared

struct GeneralInfoScreen: View {
    @Binding var path: [NavigationGraph]
    @StateObject var appState = ViewModelFactoryIOS(vm: KoinIOS.ViewModels.shared.generalInfoVM)
    
    var body: some View {
        ZStack {
            Color.themebackground.ignoresSafeArea(.all, edges: .vertical)
            ComposeRepresentable {
                ScreensIOS.shared.settings.GeneralInfoScreenVC(
                    vm: appState.vm,
                    openLicencesScreen: {
                        path.append(.settings(.licences))
                    },
                    onShowOnboarding: {
                        path.append(.settings(.onboarding))
                    },
                    onContactSupport: {
                        let email = BackendResourceIDs.shared.supportEmail
                        if let emailURL = URL(string: "mailto:\(email)?subject=Paralino%20support") {
                            UIApplication.shared.open(emailURL)
                        }
                    },
                    onSaveRecoveryKitFile: { content in
                        let url = FileManager.default.temporaryDirectory
                            .appendingPathComponent("whereabouts-recovery-kit.txt")
                        do {
                            try content.write(to: url, atomically: true, encoding: .utf8)
                            let activity = UIActivityViewController(activityItems: [url], applicationActivities: nil)
                            if let popover = activity.popoverPresentationController, let view = topViewController()?.view {
                                popover.sourceView = view
                                popover.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.midY, width: 1, height: 1)
                            }
                            topViewController()?.present(activity, animated: true)
                        } catch {
                            return
                        }
                    },
                    onPrintRecoveryKit: { content in
                        let controller = UIPrintInteractionController.shared
                        let formatter = UISimpleTextPrintFormatter(text: content)
                        formatter.font = UIFont.monospacedSystemFont(ofSize: 9, weight: .regular)
                        controller.printFormatter = formatter
                        if UIDevice.current.userInterfaceIdiom == .pad,
                           let view = topViewController()?.view {
                            controller.present(
                                from: view.bounds,
                                in: view,
                                animated: true,
                                completionHandler: nil
                            )
                        } else {
                            controller.present(animated: true, completionHandler: nil)
                        }
                    }
                )
            }
            .toolbarTitleDisplayMode(.inline)
            .ignoresSafeArea(.all, edges: .bottom)
            .navigationTitle(MR.shared.strings.settings_section_general_title.localizedString())
        }
    }
}


private func topViewController() -> UIViewController? {
    let scenes = UIApplication.shared.connectedScenes
    let windowScene = scenes.first { $0.activationState == .foregroundActive } as? UIWindowScene
        ?? scenes.compactMap { $0 as? UIWindowScene }.first
    let window = windowScene?.windows.first { $0.isKeyWindow } ?? windowScene?.windows.first
    var top = window?.rootViewController
    while let presented = top?.presentedViewController {
        top = presented
    }
    return top
}
