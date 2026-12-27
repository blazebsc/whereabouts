//
//  PasswordConfirmationScreen.swift
//  paralino-ios
//

import SwiftUI
import shared

struct PasswordConfirmationScreen: View {
    @StateObject var appState = ViewModelFactoryIOS(vm: KoinIOS.ViewModels.shared.passwordConfirmationVM)

    var body: some View {
        ComposeRepresentable {
            ScreensIOS.shared.login.PasswordConfirmationVC(
                vm: appState.vm
            )
        }
    }
}
