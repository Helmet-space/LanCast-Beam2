import Foundation

/// Values shared between the host app and the ReplayKit broadcast extension.
/// Both targets declare the same App Group in their entitlements.
enum SharedConfig {
    static let appGroupID = "group.com.lancast.screenlink"
    static let broadcastExtensionID = "com.lancast.screenlink.broadcast"
    static let defaultPort = 47821

    static var defaults: UserDefaults {
        UserDefaults(suiteName: appGroupID) ?? .standard
    }

    static var receiverHost: String {
        get { defaults.string(forKey: "receiverHost") ?? "" }
        set { defaults.set(newValue, forKey: "receiverHost") }
    }

    static var receiverPort: Int {
        get {
            let value = defaults.integer(forKey: "receiverPort")
            return (1...65535).contains(value) ? value : defaultPort
        }
        set {
            defaults.set(max(1, min(65535, newValue)), forKey: "receiverPort")
        }
    }

    static var broadcastStatus: String {
        get { defaults.string(forKey: "broadcastStatus") ?? "尚未開始投屏" }
        set {
            defaults.set(newValue, forKey: "broadcastStatus")
            defaults.set(Date().timeIntervalSince1970, forKey: "broadcastStatusTime")
        }
    }

    static func setStatus(_ value: String) {
        broadcastStatus = value
        defaults.synchronize()
    }
}
