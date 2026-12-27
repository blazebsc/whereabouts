//
//  BillingProviderIOS.swift
//  paralino-ios
//
import shared
import paralino_apple_core

// Billing is stripped from the iOS app (no paywall/subscription screens);
// same no-op provider the LSE/NSE extensions use.
class BillingProviderIOS: IBillingProvider {
    var isExternalProvider: Bool {
        return false
    }
    func startDirectPurchase(url: String) async throws {}
    func configure() async throws -> IBillingProviderSubscriptionProviderData {
        return IBillingProviderSubscriptionProviderData(plans: [], billingConfig: nil, canCloseOnboardingPaywall: true, billingSelectorPosition: nil)
    }
}
