// SPDX-FileCopyrightText: 2026 aTox Modern contributors
// SPDX-License-Identifier: GPL-3.0-only
//
// Writes Tox profiles the way aTox 0.8 (c-toxcore 0.2.20) stores them, as
// fixtures for profile compatibility tests:
//   plain.tox           tox_get_savedata() output
//   encrypted.tox       the same data, encrypted as aTox does it
//                       (tox_pass_key_derive_with_salt + tox_pass_key_encrypt)
//   expected.properties what a compatible loader must read back
//
// The identity is random on every run; commit the three files together.
// Build and run: see README.md next to this file.

#include <sodium.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <tox/tox.h>
#include <tox/toxencryptsave.h>

static const char *const NAME = "aTox fixture \xc3\x9cnic\xc3\xb6" "de \xe2\x9c\x93";
static const char *const STATUS_MESSAGE = "Savedata written by c-toxcore 0.2.20";
static const uint32_t NOSPAM = 0x0A70C5E5;
static const char *const PASSPHRASE = "fixture passphrase, not a secret";

// Public keys of two friends, added without a friend request.
static const char *const FRIENDS[] = {
    "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39",
    "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E",
};

static void die(const char *what, int code)
{
    fprintf(stderr, "error: %s (%d)\n", what, code);
    exit(1);
}

static void hex(const uint8_t *data, size_t len, char *out)
{
    for (size_t i = 0; i < len; ++i) {
        sprintf(out + 2 * i, "%02X", data[i]);
    }
}

static void unhex(const char *in, uint8_t *out, size_t len)
{
    for (size_t i = 0; i < len; ++i) {
        unsigned int byte;
        if (sscanf(in + 2 * i, "%2X", &byte) != 1) {
            die("bad hex", (int)i);
        }
        out[i] = (uint8_t)byte;
    }
}

static void write_file(const char *dir, const char *name, const uint8_t *data, size_t len)
{
    char path[4096];
    snprintf(path, sizeof path, "%s/%s", dir, name);
    FILE *f = fopen(path, "wb");
    if (f == NULL || fwrite(data, 1, len, f) != len || fclose(f) != 0) {
        die(path, 0);
    }
}

int main(int argc, char **argv)
{
    if (argc != 2) {
        fprintf(stderr, "usage: %s OUTPUT_DIR\n", argv[0]);
        return 2;
    }
    const char *out = argv[1];
    if (!tox_version_is_compatible(0, 2, 20) || tox_version_minor() != 2 || tox_version_patch() != 20) {
        die("this generator must be linked against c-toxcore 0.2.20", (int)tox_version_patch());
    }
    if (sodium_init() < 0) {
        die("sodium_init", 0);
    }

    // No network is needed to create and save a profile.
    struct Tox_Options *options = tox_options_new(NULL);
    tox_options_set_ipv6_enabled(options, false);
    tox_options_set_udp_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    Tox_Err_New err_new;
    Tox *tox = tox_new(options, &err_new);
    tox_options_free(options);
    if (tox == NULL) {
        die("tox_new", err_new);
    }

    Tox_Err_Set_Info err_info;
    if (!tox_self_set_name(tox, (const uint8_t *)NAME, strlen(NAME), &err_info)) {
        die("tox_self_set_name", err_info);
    }
    if (!tox_self_set_status_message(tox, (const uint8_t *)STATUS_MESSAGE, strlen(STATUS_MESSAGE), &err_info)) {
        die("tox_self_set_status_message", err_info);
    }
    tox_self_set_status(tox, TOX_USER_STATUS_AWAY);
    tox_self_set_nospam(tox, NOSPAM);

    for (size_t i = 0; i < sizeof FRIENDS / sizeof FRIENDS[0]; ++i) {
        uint8_t pk[TOX_PUBLIC_KEY_SIZE];
        unhex(FRIENDS[i], pk, sizeof pk);
        Tox_Err_Friend_Add err_add;
        if (tox_friend_add_norequest(tox, pk, &err_add) == UINT32_MAX) {
            die("tox_friend_add_norequest", err_add);
        }
    }

    size_t plain_len = tox_get_savedata_size(tox);
    uint8_t *plain = malloc(plain_len);
    tox_get_savedata(tox, plain);
    write_file(out, "plain.tox", plain, plain_len);

    uint8_t salt[TOX_PASS_SALT_LENGTH];
    randombytes_buf(salt, sizeof salt);
    Tox_Err_Key_Derivation err_derive;
    Tox_Pass_Key *key = tox_pass_key_derive_with_salt(
        (const uint8_t *)PASSPHRASE, strlen(PASSPHRASE), salt, &err_derive);
    if (key == NULL) {
        die("tox_pass_key_derive_with_salt", err_derive);
    }
    size_t encrypted_len = plain_len + TOX_PASS_ENCRYPTION_EXTRA_LENGTH;
    uint8_t *encrypted = malloc(encrypted_len);
    Tox_Err_Encryption err_encrypt;
    if (!tox_pass_key_encrypt(key, plain, plain_len, encrypted, &err_encrypt)) {
        die("tox_pass_key_encrypt", err_encrypt);
    }
    tox_pass_key_free(key);
    write_file(out, "encrypted.tox", encrypted, encrypted_len);

    uint8_t pk[TOX_PUBLIC_KEY_SIZE];
    uint8_t address[TOX_ADDRESS_SIZE];
    char pk_hex[2 * TOX_PUBLIC_KEY_SIZE + 1];
    char address_hex[2 * TOX_ADDRESS_SIZE + 1];
    tox_self_get_public_key(tox, pk);
    tox_self_get_address(tox, address);
    hex(pk, sizeof pk, pk_hex);
    hex(address, sizeof address, address_hex);

    char path[4096];
    snprintf(path, sizeof path, "%s/expected.properties", out);
    FILE *f = fopen(path, "w");
    if (f == NULL) {
        die(path, 0);
    }
    fprintf(f, "# Written by scripts/fixtures/legacy-savedata/make-savedata.c\n");
    fprintf(f, "toxcore_version=%u.%u.%u\n", tox_version_major(), tox_version_minor(), tox_version_patch());
    fprintf(f, "public_key=%s\n", pk_hex);
    fprintf(f, "address=%s\n", address_hex);
    fprintf(f, "nospam=%08X\n", NOSPAM);
    // Escaped so that java.util.Properties reads it back as UTF-8 text.
    fprintf(f, "name=aTox fixture \\u00DCnic\\u00F6de \\u2713\n");
    fprintf(f, "status_message=%s\n", STATUS_MESSAGE);
    fprintf(f, "status=AWAY\n");
    fprintf(f, "friends=%s,%s\n", FRIENDS[0], FRIENDS[1]);
    fprintf(f, "passphrase=%s\n", PASSPHRASE);
    if (fclose(f) != 0) {
        die(path, 0);
    }

    free(encrypted);
    free(plain);
    tox_kill(tox);
    printf("%s\n", pk_hex);
    return 0;
}
