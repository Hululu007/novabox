// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
//
// NovaBox HarmonyOS edition — HikerView (海阔) host bridge.
//
// The Hiker native rule runtime (`shared/catpaw/drpy-hiker-runtime.js`) is plain
// JavaScript, so the embedded Dart/QuickJS worker can run it unchanged next to
// `drpy-core.js`. Most of the host surface it expects already exists in the
// embedded engine (`req`, `local`, `nodeCipher`, `rsaPublicEncrypt`,
// `crypto.getRandomValues`, `eval`); the pieces below cover the remainder.
//
// Everything in this file is intentionally free of Flutter and of the upstream
// engine's private members so it can be dropped next to
// `catpaw_embedded_engine.dart` without forking that file.
library novabox_hiker_host;

import 'dart:convert';
import 'dart:typed_data';

import 'catpaw_crypto.dart';

/// JavaScript shim that publishes the bridge functions the Hiker runtime calls.
///
/// `nodeDigest` is the only host bridge the Hiker runtime cannot emulate on its
/// own: it backs the `java.security.MessageDigest` stand-in, which Hiker pages
/// use for MD5/SHA request signing.
const String hikerHostBridgeJs = r'''
globalThis.nodeDigest = function (algorithm, dataB64) {
  try {
    return JSON.parse(__hikerDigest(String(algorithm || ''), String(dataB64 || '')));
  } catch (error) {
    throw new Error('drpy_crypto_invalid');
  }
};
''';

/// Computes the digest bytes the Hiker `MessageDigest` stand-in expects.
///
/// [algorithm] accepts the usual JDK names (`MD5`, `SHA-1`, `SHA-256`, …) and
/// [dataB64] carries the digested bytes as base64. The result is returned as a
/// plain byte list so the bridge can serialise it as a JSON array.
List<int> hikerDigestBytes(String algorithm, String dataB64) {
  final Uint8List input;
  try {
    input = base64Decode(dataB64);
  } on FormatException {
    throw const FormatException('drpy_crypto_invalid');
  }
  try {
    return CatPawCrypto.hashBytes(algorithm, input).toList();
  } on FormatException {
    throw const FormatException('drpy_crypto_invalid');
  }
}
