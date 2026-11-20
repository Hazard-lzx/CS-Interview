package com.csinterview.user.crypto;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * AES-256-GCM 加解密（BYOK Key 落库加密）
 * <p>密文格式：nonce(12B) + ciphertext+tag(16B)，存 VARBINARY(512)
 */
public final class AesGcmCrypto {

    private static final int NONCE_LEN = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public AesGcmCrypto(String hexKey) {
        byte[] keyBytes = HexFormat.of().parseHex(hexKey);
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("AES 密钥须为 32 字节（64 个 hex 字符）");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    /** 加密，返回 nonce + ciphertext+tag */
    public byte[] encrypt(String plaintext) {
        try {
            byte[] nonce = new byte[NONCE_LEN];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[nonce.length + ct.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(ct, 0, out, nonce.length, ct.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM 加密失败", e);
        }
    }

    /** 解密 encrypt 的输出 */
    public String decrypt(byte[] blob) {
        if (blob == null || blob.length <= NONCE_LEN) {
            throw new IllegalArgumentException("密文格式非法");
        }
        try {
            byte[] nonce = new byte[NONCE_LEN];
            System.arraycopy(blob, 0, nonce, 0, NONCE_LEN);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] pt = cipher.doFinal(blob, NONCE_LEN, blob.length - NONCE_LEN);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM 解密失败（密钥是否变更？）", e);
        }
    }
}
