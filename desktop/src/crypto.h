// The few building blocks the protocol needs, on top of OpenSSL.
#pragma once

#include "wire.h"

#include <memory>
#include <optional>

typedef struct evp_pkey_st EVP_PKEY;
typedef struct evp_cipher_ctx_st EVP_CIPHER_CTX;

namespace symbolon {

using Key = std::array<uint8_t, 32>;
using PublicKey = std::array<uint8_t, 65>;
using Nonce = std::array<uint8_t, 16>;

void randomBytes(uint8_t *out, size_t n);
template <size_t N> std::array<uint8_t, N> randomArray()
{
    std::array<uint8_t, N> a;
    randomBytes(a.data(), N);
    return a;
}

Key sha256(std::initializer_list<View> parts);
Key hmac(View key, std::initializer_list<View> parts);
bool equalConstantTime(View a, View b);
Bytes hkdf(View secret, View salt, std::string_view info, size_t length);
// Whether the owner of the P-256 key has signed the text (ECDSA with SHA-256, in DER).
bool verify(const PublicKey &key, View text, View signature);
// The same with an RSA key of at least 2048 bits, in PEM (PKCS #1 v1.5 with SHA-256).
bool verifyRsa(std::string_view pem, View text, View signature);

// What Quick Share uses besides: AES-256-CBC with padding, and AES-128-GCM with the nonce before and the tag after the text.
std::array<uint8_t, 64> sha512(View text);
Bytes cbcSeal(View key, View start, View plain);
std::optional<Bytes> cbcOpen(View key, View start, View sealed);
std::optional<Bytes> gcmOpen(View key, View header, View sealed);

// A P-256 key pair that lives for one pairing or one session.
class KeyPair {
public:
    KeyPair();
    const PublicKey &publicKey() const { return m_public; }
    // Empty if the other key is not a valid point on the curve.
    std::optional<Key> agree(const PublicKey &other) const;
    // ECDSA with SHA-256: both numbers with 32 bytes each.
    std::array<uint8_t, 64> sign(View text) const;

private:
    std::shared_ptr<EVP_PKEY> m_key;
    PublicKey m_public{};
};

// AES-256-GCM for one direction of a session.
class Cipher {
public:
    explicit Cipher(View key);
    Bytes seal(uint64_t counter, View header, View plain) const;
    std::optional<Bytes> open(uint64_t counter, View header, View sealed) const;

private:
    Key m_key{};
    std::shared_ptr<EVP_CIPHER_CTX> m_context;
};

// Remembers the last 64 packet counters so that no packet counts twice.
class ReplayWindow {
public:
    bool accept(uint64_t counter);

private:
    uint64_t m_highest = 0;
    uint64_t m_seen = 0;
};

}  // namespace symbolon
