import Foundation
import Security

/**
 * Anonymous Firebase sign-in, same as the Android app (FirebaseAuthRepository.kt), but through the
 * Firebase Auth REST API so the app needs no Firebase SDK. The ID token is sent as
 * "Authorization: Bearer <token>" to the store server and the AI server.
 *
 * The refresh token is kept in the Keychain, so the phone keeps the same anonymous user between
 * launches. ID tokens last one hour and are refreshed a minute before they expire.
 */
actor FirebaseAuth {
    static let shared = FirebaseAuth()

    private var idToken: String?
    private var expiresAt = Date.distantPast
    private var pending: Task<String, Error>?

    private let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        return URLSession(configuration: config)
    }()

    /// A valid ID token; signs in anonymously the first time.
    /// [forceRefresh] = true after the server rejected the token (HTTP 401).
    func idTokenValue(forceRefresh: Bool = false) async throws -> String {
        if forceRefresh { idToken = nil }
        if let idToken, Date() < expiresAt.addingTimeInterval(-60) { return idToken }
        if let pending { return try await pending.value }
        let task = Task { try await self.signIn() }
        pending = task
        do {
            let token = try await task.value
            pending = nil
            return token
        } catch {
            pending = nil
            throw error
        }
    }

    private func signIn() async throws -> String {
        if let refresh = Keychain.read(Self.refreshKey) {
            do {
                return try await refreshToken(refresh)
            } catch let error as AuthError where error.rejected {
                // The anonymous user was removed or the token revoked: start a new anonymous user.
                Keychain.delete(Self.refreshKey)
            }
        }
        return try await signUpAnonymously()
    }

    private func signUpAnonymously() async throws -> String {
        var request = URLRequest(url: URL(string: "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=\(FirebaseConfig.apiKey)")!)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: ["returnSecureToken": true])
        let response: SignUpResponse = try await send(request)
        store(idToken: response.idToken, refreshToken: response.refreshToken, expiresIn: response.expiresIn)
        NSLog("FirebaseAuth: signed in anonymously")
        return response.idToken
    }

    private func refreshToken(_ refresh: String) async throws -> String {
        var request = URLRequest(url: URL(string: "https://securetoken.googleapis.com/v1/token?key=\(FirebaseConfig.apiKey)")!)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var form = URLComponents()
        form.queryItems = [URLQueryItem(name: "grant_type", value: "refresh_token"), URLQueryItem(name: "refresh_token", value: refresh)]
        request.httpBody = form.percentEncodedQuery?.data(using: .utf8)
        let response: RefreshResponse = try await send(request)
        store(idToken: response.idToken, refreshToken: response.refreshToken, expiresIn: response.expiresIn)
        return response.idToken
    }

    private func store(idToken: String, refreshToken: String, expiresIn: String) {
        self.idToken = idToken
        expiresAt = Date().addingTimeInterval(Double(expiresIn) ?? 3600)
        Keychain.write(Self.refreshKey, refreshToken)
    }

    private func send<T: Decodable>(_ request: URLRequest) async throws -> T {
        let (data, response) = try await session.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status) else {
            let message = (try? JSONDecoder().decode(ErrorResponse.self, from: data))?.error.message ?? "HTTP \(status)"
            throw AuthError(message: "Sign-in failed: \(message)", rejected: (400...403).contains(status))
        }
        return try JSONDecoder().decode(T.self, from: data)
    }

    private static let refreshKey = "firebase_refresh_token_\(FirebaseConfig.projectId)"

    struct AuthError: LocalizedError {
        let message: String
        /// Firebase refused the request (bad or revoked token), as opposed to a network problem.
        let rejected: Bool
        var errorDescription: String? { message }
    }

    private struct SignUpResponse: Decodable {
        let idToken: String
        let refreshToken: String
        let expiresIn: String
    }

    private struct RefreshResponse: Decodable {
        let idToken: String
        let refreshToken: String
        let expiresIn: String
        enum CodingKeys: String, CodingKey {
            case idToken = "id_token", refreshToken = "refresh_token", expiresIn = "expires_in"
        }
    }

    private struct ErrorResponse: Decodable {
        struct Body: Decodable { let message: String }
        let error: Body
    }
}

/// Minimal Keychain storage for one string per key (this app only).
enum Keychain {
    private static func query(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "nl.fontys.foodcompass",
         kSecAttrAccount as String: key]
    }

    static func read(_ key: String) -> String? {
        var q = query(key)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func write(_ key: String, _ value: String) {
        let data = Data(value.utf8)
        let status = SecItemUpdate(query(key) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecItemNotFound {
            var q = query(key)
            q[kSecValueData as String] = data
            q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            SecItemAdd(q as CFDictionary, nil)
        }
    }

    static func delete(_ key: String) { SecItemDelete(query(key) as CFDictionary) }
}
