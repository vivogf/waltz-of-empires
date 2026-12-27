import CryptoKit
import Foundation
import Security

private let service = "io.github.ray.waltz.mac-secrets"
private let account = "local-storage-v1"
private let header = Data([0x57, 0x4d, 0x53, 0x01])
private let overhead = 4 + 12 + 16
private let maxPlaintext = 1 << 20

private enum SecretError: Error {
    case storage
    case invalidRecord
}

private enum Operation: String {
    case protect = "--protect"
    case unprotect = "--unprotect"
}

private func keyFromKeychain(create: Bool) throws -> SymmetricKey {
    // The user's default file-based keychain works with the ad-hoc-signed helper.
    // Its default access control trusts the creating executable.
    var keychain: SecKeychain?
    guard SecKeychainCopyDefault(&keychain) == errSecSuccess, let keychain else {
        throw SecretError.storage
    }
    let item: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: service,
        kSecAttrAccount as String: account,
    ]
    var query = item
    query[kSecMatchSearchList as String] = [keychain]
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    query[kSecReturnData as String] = true
    var result: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &result)
    if status == errSecSuccess {
        guard let data = result as? Data, data.count == 32 else { throw SecretError.storage }
        return SymmetricKey(data: data)
    }
    guard create, status == errSecItemNotFound else { throw SecretError.storage }

    let key = SymmetricKey(size: .bits256)
    let label = "Waltz of Empires local storage"
    var access: SecAccess?
    guard SecAccessCreate(label as CFString, nil, &access) == errSecSuccess, let access else {
        throw SecretError.storage
    }
    var addition = item
    addition[kSecUseKeychain as String] = keychain
    addition[kSecAttrAccess as String] = access
    addition[kSecAttrLabel as String] = label
    addition[kSecValueData as String] = key.withUnsafeBytes { Data($0) }
    let added = SecItemAdd(addition as CFDictionary, nil)
    if added == errSecDuplicateItem {
        // Another process initialized the item first. Keep that key.
        return try keyFromKeychain(create: false)
    }
    guard added == errSecSuccess else { throw SecretError.storage }
    return key
}

private func readInput(_ pipe: FileHandle, limit: Int) throws -> Data {
    var input = Data()
    while input.count <= limit {
        let request = min(32_768, limit + 1 - input.count)
        guard let next = try pipe.read(upToCount: request), !next.isEmpty else { break }
        input.append(next)
    }
    guard !input.isEmpty, input.count <= limit else { throw SecretError.invalidRecord }
    return input
}

func runMacSecrets(
    arguments: [String],
    input: FileHandle = .standardInput,
    output: FileHandle = .standardOutput,
    loadKey: (Bool) throws -> SymmetricKey
) -> Int32 {
    guard arguments.count == 1, let operation = Operation(rawValue: arguments[0]) else { return 2 }
    do {
        let value = try readInput(input, limit: maxPlaintext + (operation == .protect ? 0 : overhead))
        let result: Data
        switch operation {
        case .protect:
            let key = try loadKey(true)
            let box = try AES.GCM.seal(value, using: key, authenticating: header)
            guard let combined = box.combined else { throw SecretError.invalidRecord }
            result = header + combined
        case .unprotect:
            guard value.count > overhead, value.starts(with: header) else { throw SecretError.invalidRecord }
            let key = try loadKey(false)
            let box = try AES.GCM.SealedBox(combined: value.dropFirst(header.count))
            result = try AES.GCM.open(box, using: key, authenticating: header)
        }
        try output.write(contentsOf: result)
        return 0
    } catch {
        // A failed command has no output and keeps the Keychain error and input private.
        return 1
    }
}

#if !WALTZ_MAC_SECRETS_TEST
@main
private enum MacSecretsTool {
    static func main() {
        exit(runMacSecrets(arguments: Array(CommandLine.arguments.dropFirst()), loadKey: keyFromKeychain))
    }
}
#endif
