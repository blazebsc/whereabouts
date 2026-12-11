//
//  SendableSwiftUtils+Ext.swift
//  paralino_apple_core
//
//  Created by Zelimir on 2026-11-03.
//

import shared

// Logr is set once at startup and it is called from every thread
extension shared.Logr: @retroactive @unchecked Sendable {}

// Kotlin enums are immutable singletons
extension ConditionRequestType: @retroactive @unchecked Sendable {}
