// swift-tools-version:5.9
// Noyau portable du protocole Poignet : compilé dans l'app watchOS (CryptoKit)
// et testé sous Linux/macOS (swift-crypto, API identique à CryptoKit).
import PackageDescription

let package = Package(
    name: "PoignetCore",
    platforms: [.watchOS(.v10), .iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "PoignetCore", targets: ["PoignetCore"]),
    ],
    dependencies: [
        .package(url: "https://github.com/apple/swift-crypto.git", "3.0.0" ..< "6.0.0"),
    ],
    targets: [
        .target(
            name: "PoignetCore",
            dependencies: [
                .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux])),
            ]
        ),
        .testTarget(
            name: "PoignetCoreTests",
            dependencies: ["PoignetCore"],
            resources: [.copy("test-vectors.json")]
        ),
    ]
)
