import CryptoKit
import Foundation

@main
private enum MacSecretsFixture {
    static func main() {
        exit(runMacSecrets(arguments: Array(CommandLine.arguments.dropFirst())) { _ in
            // A fixed synthetic fixture key lets separate test processes read each other's records.
            SymmetricKey(data: Data(repeating: 0x5a, count: 32))
        })
    }
}
