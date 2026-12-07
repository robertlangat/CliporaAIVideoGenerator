import Foundation
import Observation
import Security

@Observable
final class AppSettings {
    private let defaults: UserDefaults

    /// Fresh installs start in Demo mode so the app works with no server or credentials.
    private(set) var demoMode: Bool
    /// Simulator: http://localhost:8000. iPhone: http://<your Mac's LAN IP>:8000, or your https server.
    private(set) var apiBaseURL: String
    private(set) var notificationsEnabled: Bool

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        demoMode = defaults.object(forKey: "demo_mode") as? Bool ?? true
        apiBaseURL = defaults.string(forKey: "api_base_url") ?? "http://localhost:8000"
        notificationsEnabled = defaults.bool(forKey: "notifications")
    }

    func setDemoMode(_ on: Bool) { demoMode = on; defaults.set(on, forKey: "demo_mode") }

    func setAPIBaseURL(_ url: String) {
        var clean = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while clean.hasSuffix("/") { clean.removeLast() }
        apiBaseURL = clean
        defaults.set(clean, forKey: "api_base_url")
        authToken = nil
    }

    func setNotificationsEnabled(_ on: Bool) { notificationsEnabled = on; defaults.set(on, forKey: "notifications") }

    var deviceID: String {
        if let id = defaults.string(forKey: "device_id") { return id }
        let id = UUID().uuidString
        defaults.set(id, forKey: "device_id")
        return id
    }

    /// Device-scoped bearer token, stored in the Keychain.
    var authToken: String? {
        get { Keychain.read("clipora.auth_token") }
        set { if let v = newValue { Keychain.write("clipora.auth_token", v) } else { Keychain.delete("clipora.auth_token") } }
    }
}

enum Keychain {
    private static func query(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: key, kSecAttrService as String: "com.clipora"]
    }

    static func read(_ key: String) -> String? {
        var q = query(key)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func write(_ key: String, _ value: String) {
        delete(key)
        var q = query(key)
        q[kSecValueData as String] = Data(value.utf8)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }

    static func delete(_ key: String) { SecItemDelete(query(key) as CFDictionary) }
}
