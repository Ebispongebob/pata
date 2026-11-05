// Failure cases: dispatch leaks a vault path or credentials, retries change the request, or an HTTP success is
// mistaken for a queued task without a valid receipt.
import Testing
import Foundation
import CryptoKit
import PataCore
@testable import PataUI

@Suite("Autoloop dispatch")
struct AutoloopTests {
    @Test("Saved task snapshots are stable and contain no execution settings or local path")
    func payload() throws {
        let task = PataCore.Task(id: "t-test", title: "整理记录", description: "读取完整任务。", updatedAt: Date(timeIntervalSince1970: 1730000000))
        let first = try AutoloopClient.payload(task: task, vaultPath: "/test/vault")
        #expect(first == (try AutoloopClient.payload(task: task, vaultPath: "/test/vault")))
        let value = try #require(JSONSerialization.jsonObject(with: first) as? [String: Any])
        #expect(value["version"] as? Int == 1)
        #expect(value["type"] as? String == "task.dispatched")
        #expect((value["vault"] as? String)?.count == 64)
        #expect(!String(decoding: first, as: UTF8.self).contains("/test/vault"))
        #expect(Set(value.keys) == ["version", "type", "vault", "task"])
    }

    @Test("Signature covers the exact bytes without putting a key in the body or URL")
    func signature() throws {
        let body = Data("{\"version\":1,\"type\":\"ping\"}".utf8)
        let key = "test-only-secret"
        let request = try AutoloopClient().request(body: body, secret: key)
        #expect(request.httpBody == body)
        #expect(request.url?.absoluteString == "http://127.0.0.1:3350/v1/in/pata")
        let sign = HMAC<SHA256>.authenticationCode(for: body, using: SymmetricKey(data: Data(key.utf8))).map { String(format: "%02x", $0) }.joined()
        #expect(request.value(forHTTPHeaderField: "x-pata-signature-256") == "sha256=\(sign)")
        #expect(!String(decoding: body, as: UTF8.self).contains(key))
        #expect(throws: (any Error).self) { try AutoloopClient().request(body: body, secret: "") }
    }

    @Test("A receipt distinguishes recorded-only, queued and duplicate dispatches")
    func receipt() throws {
        let receipt = try AutoloopClient.receipt(Data(#"{"events":[{"event":1,"duplicate":false,"routed":["Pata 任务"]}]}"#.utf8))
        #expect(receipt.event == 1)
        #expect(receipt.routed == ["Pata 任务"])
        #expect(!receipt.duplicate)
        #expect(throws: (any Error).self) { try AutoloopClient.receipt(Data(#"{"ok":true}"#.utf8)) }
        #expect(throws: (any Error).self) { try AutoloopClient.receipt(Data(#"{"events":[]}"#.utf8)) }
    }
}
