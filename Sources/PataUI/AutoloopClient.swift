import Foundation
import CryptoKit
import PataCore
import PataKeychain

public enum AutoloopDispatchError: LocalizedError {
    case notConfigured, invalidRequest, rejected, uncertain, invalidReceipt

    public var errorDescription: String? {
        switch self {
        case .notConfigured: return "请先在设置中启用 Autoloop 任务下发。"
        case .invalidRequest: return "下发内容或本机中台地址不正确。"
        case .rejected: return "中台未接受下发，请检查 Pata 来源和钥匙串配置。"
        case .uncertain: return "未确认中台是否收到。请先重试同一版本，不要修改任务；中台会去重。"
        case .invalidReceipt: return "中台没有返回有效回执，请检查后台记录后再处理。"
        }
    }
}

private final class AutoloopRedirectPolicy: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

public struct AutoloopClient: Sendable {
    public static let keychainService = "com.pata.autoloop"
    public static let keychainAccount = "webhook"
    private static let session = URLSession(configuration: .ephemeral, delegate: AutoloopRedirectPolicy(), delegateQueue: nil)
    private let endpoint: URL

    public init(endpoint: URL = URL(string: "http://127.0.0.1:3350/v1/in/pata")!) {
        self.endpoint = endpoint
    }

    public static func credential(create: Bool = false) throws -> String {
        let store = DefaultKeychainStore.shared
        if let existing = try store.get(service: keychainService, account: keychainAccount), !existing.isEmpty { return existing }
        guard create else { throw AutoloopDispatchError.notConfigured }
        let secret = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0).base64EncodedString() }
        try store.set(service: keychainService, account: keychainAccount, secret: secret)
        return secret
    }

    public static func payload(task: PataCore.Task, vaultPath: String) throws -> Data {
        let vault = SHA256.hash(data: Data(URL(fileURLWithPath: vaultPath).standardizedFileURL.path.utf8)).map { String(format: "%02x", $0) }.joined()
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return try JSONSerialization.data(withJSONObject: [
            "version": 1,
            "type": "task.dispatched",
            "vault": vault,
            "task": ["id": task.id, "title": task.title, "description": task.description, "updatedAt": formatter.string(from: task.updatedAt)]
        ], options: [.sortedKeys, .withoutEscapingSlashes])
    }

    public func request(body: Data, secret: String) throws -> URLRequest {
        guard !secret.isEmpty, body.count <= 1024 * 1024,
              endpoint.scheme == "http", endpoint.host == "127.0.0.1", endpoint.path == "/v1/in/pata",
              endpoint.user == nil, endpoint.password == nil, endpoint.query == nil, endpoint.fragment == nil else {
            throw AutoloopDispatchError.invalidRequest
        }
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.timeoutInterval = 15
        request.httpBody = body
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let sign = HMAC<SHA256>.authenticationCode(for: body, using: SymmetricKey(data: Data(secret.utf8))).map { String(format: "%02x", $0) }.joined()
        request.setValue("sha256=\(sign)", forHTTPHeaderField: "x-pata-signature-256")
        return request
    }

    public struct Receipt: Decodable, Sendable {
        public let event: Int
        public let duplicate: Bool
        public let routed: [String]
    }
    private struct Envelope: Decodable { let events: [Receipt] }

    public static func receipt(_ data: Data) throws -> Receipt {
        guard let result = try? JSONDecoder().decode(Envelope.self, from: data), result.events.count == 1,
              let event = result.events.first, event.event > 0 else { throw AutoloopDispatchError.invalidReceipt }
        return event
    }

    private func send(_ body: Data, secret: String) async throws -> Data {
        let request = try request(body: body, secret: secret)
        let data: Data
        let response: URLResponse
        do { (data, response) = try await Self.session.data(for: request) }
        catch { throw AutoloopDispatchError.uncertain }
        guard let http = response as? HTTPURLResponse, http.statusCode == 200 else { throw AutoloopDispatchError.rejected }
        return data
    }

    public func check(secret: String) async throws {
        let body = try JSONSerialization.data(withJSONObject: ["version": 1, "type": "ping"])
        let result = try await send(body, secret: secret)
        guard let envelope = try? JSONDecoder().decode(Envelope.self, from: result), envelope.events.isEmpty else {
            throw AutoloopDispatchError.invalidReceipt
        }
    }

    public func dispatch(task: PataCore.Task, vaultPath: String, secret: String) async throws -> Receipt {
        try Self.receipt(await send(Self.payload(task: task, vaultPath: vaultPath), secret: secret))
    }
}
