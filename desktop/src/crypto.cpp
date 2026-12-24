#include "crypto.h"

#include <openssl/core_names.h>
#include <openssl/crypto.h>
#include <openssl/ec.h>
#include <openssl/ecdsa.h>
#include <openssl/evp.h>
#include <openssl/hmac.h>
#include <openssl/param_build.h>
#include <openssl/pem.h>
#include <openssl/rand.h>

#include <stdexcept>

namespace symbolon {

namespace {
void check(bool ok, const char *what)
{
    if (!ok)
        throw std::runtime_error(std::string("OpenSSL: ") + what);
}
}  // namespace

void randomBytes(uint8_t *out, size_t n)
{
    check(RAND_bytes(out, static_cast<int>(n)) == 1, "no random numbers");
}

Key sha256(std::initializer_list<View> parts)
{
    Key out{};
    std::unique_ptr<EVP_MD_CTX, decltype(&EVP_MD_CTX_free)> ctx(EVP_MD_CTX_new(), EVP_MD_CTX_free);
    check(EVP_DigestInit_ex(ctx.get(), EVP_sha256(), nullptr) == 1, "digest");
    for (const View part : parts)
        EVP_DigestUpdate(ctx.get(), part.data(), part.size());
    EVP_DigestFinal_ex(ctx.get(), out.data(), nullptr);
    return out;
}

Key hmac(View key, std::initializer_list<View> parts)
{
    Bytes all;
    for (const View part : parts)
        all.insert(all.end(), part.begin(), part.end());
    Key out{};
    unsigned int length = out.size();
    check(HMAC(EVP_sha256(), key.data(), static_cast<int>(key.size()), all.data(), all.size(), out.data(), &length), "HMAC");
    return out;
}

bool equalConstantTime(View a, View b)
{
    return a.size() == b.size() && CRYPTO_memcmp(a.data(), b.data(), a.size()) == 0;
}

// RFC 5869, written out: it is ten lines and the phone does exactly the same.
Bytes hkdf(View secret, View salt, std::string_view info, size_t length)
{
    const Key prk = hmac(salt, {secret});
    Bytes out;
    Bytes block;
    for (uint8_t i = 1; out.size() < length; ++i) {
        const Key next = hmac(prk, {block, asBytes(info), View(&i, 1)});
        block.assign(next.begin(), next.end());
        out.insert(out.end(), block.begin(), block.end());
    }
    out.resize(length);
    return out;
}

KeyPair::KeyPair()
    : m_key(EVP_EC_gen("P-256"), EVP_PKEY_free)
{
    check(m_key != nullptr, "key pair");
    size_t length = 0;
    check(EVP_PKEY_get_octet_string_param(m_key.get(), OSSL_PKEY_PARAM_PUB_KEY, m_public.data(), m_public.size(), &length) == 1
              && length == m_public.size(),
          "public key");
}

namespace {
using AnyKey = std::unique_ptr<EVP_PKEY, decltype(&EVP_PKEY_free)>;

AnyKey keyOf(const PublicKey &bytes)
{
    std::unique_ptr<EVP_PKEY_CTX, decltype(&EVP_PKEY_CTX_free)> make(EVP_PKEY_CTX_new_from_name(nullptr, "EC", nullptr), EVP_PKEY_CTX_free);
    char group[] = "prime256v1";
    OSSL_PARAM params[] = {
        OSSL_PARAM_construct_utf8_string(OSSL_PKEY_PARAM_GROUP_NAME, group, 0),
        OSSL_PARAM_construct_octet_string(OSSL_PKEY_PARAM_PUB_KEY, const_cast<uint8_t *>(bytes.data()), bytes.size()),
        OSSL_PARAM_construct_end(),
    };
    EVP_PKEY *raw = nullptr;
    if (bytes[0] != 0x04 || EVP_PKEY_fromdata_init(make.get()) != 1 || EVP_PKEY_fromdata(make.get(), &raw, EVP_PKEY_PUBLIC_KEY, params) != 1)
        raw = nullptr;
    return {raw, EVP_PKEY_free};
}
}  // namespace

bool verify(const PublicKey &key, View text, View signature)
{
    const AnyKey signer = keyOf(key);
    if (!signer)
        return false;
    std::unique_ptr<EVP_PKEY_CTX, decltype(&EVP_PKEY_CTX_free)> look(EVP_PKEY_CTX_new(signer.get(), nullptr), EVP_PKEY_CTX_free);
    if (EVP_PKEY_public_check(look.get()) != 1)
        return false;
    std::unique_ptr<EVP_MD_CTX, decltype(&EVP_MD_CTX_free)> ctx(EVP_MD_CTX_new(), EVP_MD_CTX_free);
    return EVP_DigestVerifyInit(ctx.get(), nullptr, EVP_sha256(), nullptr, signer.get()) == 1
        && EVP_DigestVerify(ctx.get(), signature.data(), signature.size(), text.data(), text.size()) == 1;
}

bool verifyRsa(std::string_view pem, View text, View signature)
{
    std::unique_ptr<BIO, decltype(&BIO_free_all)> source(BIO_new_mem_buf(pem.data(), static_cast<int>(pem.size())), BIO_free_all);
    if (!source)
        return false;
    const AnyKey signer(PEM_read_bio_PUBKEY(source.get(), nullptr, nullptr, nullptr), EVP_PKEY_free);
    if (!signer || EVP_PKEY_get_base_id(signer.get()) != EVP_PKEY_RSA || EVP_PKEY_get_bits(signer.get()) < 2048)
        return false;
    std::unique_ptr<EVP_MD_CTX, decltype(&EVP_MD_CTX_free)> ctx(EVP_MD_CTX_new(), EVP_MD_CTX_free);
    return EVP_DigestVerifyInit(ctx.get(), nullptr, EVP_sha256(), nullptr, signer.get()) == 1
        && EVP_DigestVerify(ctx.get(), signature.data(), signature.size(), text.data(), text.size()) == 1;
}

std::optional<Key> KeyPair::agree(const PublicKey &other) const
{
    const AnyKey peer = keyOf(other);
    if (!peer)
        return {};
    std::unique_ptr<EVP_PKEY_CTX, decltype(&EVP_PKEY_CTX_free)> ctx(EVP_PKEY_CTX_new(m_key.get(), nullptr), EVP_PKEY_CTX_free);
    Key out{};
    size_t length = out.size();
    // set_peer also checks that the point lies on the curve
    if (EVP_PKEY_derive_init(ctx.get()) != 1 || EVP_PKEY_derive_set_peer(ctx.get(), peer.get()) != 1
        || EVP_PKEY_derive(ctx.get(), out.data(), &length) != 1 || length != out.size())
        return {};
    return out;
}

std::array<uint8_t, 64> KeyPair::sign(View text) const
{
    std::unique_ptr<EVP_MD_CTX, decltype(&EVP_MD_CTX_free)> ctx(EVP_MD_CTX_new(), EVP_MD_CTX_free);
    std::array<uint8_t, 80> der{};
    size_t length = der.size();
    check(EVP_DigestSignInit(ctx.get(), nullptr, EVP_sha256(), nullptr, m_key.get()) == 1 && EVP_DigestSign(ctx.get(), der.data(), &length, text.data(), text.size()) == 1, "signing");
    const uint8_t *at = der.data();
    const std::unique_ptr<ECDSA_SIG, decltype(&ECDSA_SIG_free)> both(d2i_ECDSA_SIG(nullptr, &at, static_cast<long>(length)), ECDSA_SIG_free);
    std::array<uint8_t, 64> out{};
    check(both && BN_bn2binpad(ECDSA_SIG_get0_r(both.get()), out.data(), 32) == 32 && BN_bn2binpad(ECDSA_SIG_get0_s(both.get()), out.data() + 32, 32) == 32, "signature");
    return out;
}

std::array<uint8_t, 64> sha512(View text)
{
    std::array<uint8_t, 64> out{};
    check(EVP_Digest(text.data(), text.size(), out.data(), nullptr, EVP_sha512(), nullptr) == 1, "digest");
    return out;
}

namespace {
using Context = std::unique_ptr<EVP_CIPHER_CTX, decltype(&EVP_CIPHER_CTX_free)>;
}

Bytes cbcSeal(View key, View start, View plain)
{
    check(key.size() == 32 && start.size() == 16, "key size");
    const Context ctx(EVP_CIPHER_CTX_new(), EVP_CIPHER_CTX_free);
    Bytes out(plain.size() + 16);
    int n = 0;
    int last = 0;
    check(EVP_EncryptInit_ex(ctx.get(), EVP_aes_256_cbc(), nullptr, key.data(), start.data()) == 1
              && EVP_EncryptUpdate(ctx.get(), out.data(), &n, plain.data(), static_cast<int>(plain.size())) == 1 && EVP_EncryptFinal_ex(ctx.get(), out.data() + n, &last) == 1,
          "encrypting");
    out.resize(static_cast<size_t>(n + last));
    return out;
}

std::optional<Bytes> cbcOpen(View key, View start, View sealed)
{
    if (key.size() != 32 || start.size() != 16 || sealed.empty() || sealed.size() % 16 != 0)
        return {};
    const Context ctx(EVP_CIPHER_CTX_new(), EVP_CIPHER_CTX_free);
    Bytes out(sealed.size() + 16);
    int n = 0;
    int last = 0;
    if (EVP_DecryptInit_ex(ctx.get(), EVP_aes_256_cbc(), nullptr, key.data(), start.data()) != 1
        || EVP_DecryptUpdate(ctx.get(), out.data(), &n, sealed.data(), static_cast<int>(sealed.size())) != 1 || EVP_DecryptFinal_ex(ctx.get(), out.data() + n, &last) != 1)
        return {};
    out.resize(static_cast<size_t>(n + last));
    return out;
}

std::optional<Bytes> gcmOpen(View key, View header, View sealed)
{
    if (key.size() != 16 || sealed.size() <= 28)
        return {};
    const View text = sealed.subspan(12, sealed.size() - 28);
    const Context ctx(EVP_CIPHER_CTX_new(), EVP_CIPHER_CTX_free);
    Bytes out(text.size());
    int n = 0;
    bool ok = EVP_DecryptInit_ex(ctx.get(), EVP_aes_128_gcm(), nullptr, key.data(), sealed.data()) == 1;
    ok = ok && EVP_DecryptUpdate(ctx.get(), nullptr, &n, header.data(), static_cast<int>(header.size())) == 1;
    ok = ok && EVP_DecryptUpdate(ctx.get(), out.data(), &n, text.data(), static_cast<int>(text.size())) == 1;
    ok = ok && EVP_CIPHER_CTX_ctrl(ctx.get(), EVP_CTRL_GCM_SET_TAG, 16, const_cast<uint8_t *>(sealed.data() + sealed.size() - 16)) == 1;
    ok = ok && EVP_DecryptFinal_ex(ctx.get(), out.data() + n, &n) == 1;
    if (!ok)
        return {};
    return out;
}

Cipher::Cipher(View key)
    : m_context(EVP_CIPHER_CTX_new(), EVP_CIPHER_CTX_free)
{
    check(key.size() == m_key.size(), "key size");
    std::memcpy(m_key.data(), key.data(), key.size());
}

namespace {
std::array<uint8_t, 12> gcmNonce(uint64_t counter)
{
    std::array<uint8_t, 12> nonce{};
    for (int i = 0; i < 8; ++i)
        nonce[4 + i] = static_cast<uint8_t>(counter >> (56 - 8 * i));
    return nonce;
}
}  // namespace

Bytes Cipher::seal(uint64_t counter, View header, View plain) const
{
    const auto nonce = gcmNonce(counter);
    EVP_CIPHER_CTX *ctx = m_context.get();
    Bytes out(plain.size() + 16);
    int n = 0;
    bool ok = EVP_EncryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, m_key.data(), nonce.data()) == 1;
    ok = ok && EVP_EncryptUpdate(ctx, nullptr, &n, header.data(), static_cast<int>(header.size())) == 1;
    ok = ok && EVP_EncryptUpdate(ctx, out.data(), &n, plain.data(), static_cast<int>(plain.size())) == 1;
    ok = ok && EVP_EncryptFinal_ex(ctx, out.data() + n, &n) == 1;
    ok = ok && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_GET_TAG, 16, out.data() + plain.size()) == 1;
    check(ok, "encrypting");
    return out;
}

std::optional<Bytes> Cipher::open(uint64_t counter, View header, View sealed) const
{
    if (sealed.size() < 16)
        return {};
    const auto nonce = gcmNonce(counter);
    const size_t length = sealed.size() - 16;
    EVP_CIPHER_CTX *ctx = m_context.get();
    Bytes out(length);
    uint8_t none = 0;
    uint8_t *target = length ? out.data() : &none;
    int n = 0;
    bool ok = EVP_DecryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr, m_key.data(), nonce.data()) == 1;
    ok = ok && EVP_DecryptUpdate(ctx, nullptr, &n, header.data(), static_cast<int>(header.size())) == 1;
    ok = ok && EVP_DecryptUpdate(ctx, target, &n, sealed.data(), static_cast<int>(length)) == 1;
    ok = ok && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_TAG, 16, const_cast<uint8_t *>(sealed.data() + length)) == 1;
    ok = ok && EVP_DecryptFinal_ex(ctx, target + n, &n) == 1;
    if (!ok)
        return {};
    return out;
}

bool ReplayWindow::accept(uint64_t counter)
{
    if (counter == 0)
        return false;
    if (counter > m_highest) {
        const uint64_t step = counter - m_highest;
        m_seen = step >= 64 ? 0 : m_seen << step;
        m_seen |= 1;
        m_highest = counter;
        return true;
    }
    const uint64_t age = m_highest - counter;
    if (age >= 64 || (m_seen >> age & 1))
        return false;
    m_seen |= uint64_t(1) << age;
    return true;
}

}  // namespace symbolon
