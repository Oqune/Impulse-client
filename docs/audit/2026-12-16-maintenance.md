# Impulse Client review · 2026-12-16

Baseline 93fbc65. JDK 21, Kotlin 2.4.0, bcprov-jdk18on 1.84.
The provider generated ML-KEM-768 public keys (OID 2.16.840.1.101.3.4.4.2)
and legacy Dilithium3 (1.3.6.1.4.1.2.267.12.6.5). The new test pins both
identifiers and performs a 1088-byte encapsulation round trip. Temporary
key arrays are cleared in finally blocks. Java providers and the VM can retain
other copies. Wire v3 and key encodings are unchanged.

[Research note and calculation](../research/ml-kem/README.md).
The adaptive K-PKE estimate is a mathematical result under assumptions.
It does not measure application reliability or identify an attack.

## Distribution review

The project retains its MIT license. Assets under app/src/main/assets/licenses
carry the project text, bcprov's embedded license, the Apache 2.0 text and the
SIL OFL 1.1 with the two TTF copyright statements (JetBrains Mono 2.211,
Orbitron 2.001). Keep upstream META-INF notices when merging Java resources.
The former app/libs stubs, compiled probes and backup were not referenced by
the build. The implementation uses DitchOoM, not android.net.http stubs.

Before distribution, reconcile the resolved releaseRuntimeClasspath and
native AAR contents with the packaged notices, including transitive quiche
components. Google ML Kit has separate [terms](https://developers.google.com/ml-kit/terms).
The current alignment task can rewrite native libraries. Review the applicable
redistribution and modification terms for each affected binary, and prefer
upstream 16 KiB-ready artifacts. Do not infer permission from the project MIT
license. This review does not certify third-party compliance.

## Validation scope

Standalone JVM coverage includes crypto, attestation, wire parsing, replay,
connection identity, backups, logs, pending messages and retry behavior.
It uses Robolectric android-all for Android classes. The device UI, keystore,
real QUIC sessions and release signing require separate tests. For full
Android gates see the PR checks. No release is part of this change.

Current v4 backups preserve both key pairs. Private export buffers and
the import decryption key now have exception-path cleanup. The inner
payload parser checks both lengths before copying secrets. The standalone
JVM run passed 129 tests, including malformed input and a byte-for-byte
layout check. This does not cover platform document pickers or Android
KeyStore. Old v1 files without a matching public key still need a separate
recovery and compatibility review before relying on them for restoration.
