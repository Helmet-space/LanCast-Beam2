import Foundation
import Network

/// Opens a short TCP connection to the receiver so iOS asks for local-network
/// permission while the host app is in the foreground. ReplayKit extensions cannot
/// reliably present that permission prompt themselves.
enum LocalNetworkPrimer {
    static func test(host: String, port: UInt16, completion: @escaping (Bool, String) -> Void) {
        guard !host.isEmpty, let nwPort = NWEndpoint.Port(rawValue: port) else {
            completion(false, "接收端位址無效。")
            return
        }
        let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: .tcp)
        let lock = NSLock()
        var finished = false

        func finish(_ ok: Bool, _ message: String) {
            lock.lock()
            if finished {
                lock.unlock()
                return
            }
            finished = true
            lock.unlock()
            DispatchQueue.main.async {
                completion(ok, message)
            }
            connection.cancel()
        }

        connection.stateUpdateHandler = { state in
            switch state {
            case .ready:
                finish(true, "連線成功，接收端已上線。")
            case .failed(let error):
                finish(false, "連線失敗：\(error.localizedDescription)")
            case .waiting:
                // .waiting also occurs while iOS is showing the Local Network
                // permission prompt. Do not cancel; the timeout handles real failures.
                break
            default:
                break
            }
        }
        connection.start(queue: .global(qos: .userInitiated))
        DispatchQueue.global().asyncAfter(deadline: .now() + 6) {
            finish(false, "連線逾時，請檢查 IP、連接埠和同一局域網。")
        }
    }
}
