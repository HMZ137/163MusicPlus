package com.qinghe.music163pro.util;

import android.util.Base64;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cookie 备份的加解密（2026-12-12 新增）。
 *
 * <p><b>为什么加密</b>：备份文件必须放在公共外部存储（{@code /sdcard/163Music/cookie.txt}）
 * 才能在卸载重装后存活，但这也意味着 USB 连线、文件管理器、任意应用都能读到明文 ——
 * 而 Cookie 等同于账号凭证。加密后即使文件被拿走，没有本应用的密钥也只是密文。</p>
 *
 * <p><b>算法</b>：AES-256-GCM，12 字节随机 IV，128 位认证标签。IV 与密文一起
 * base64（{@code IV || ciphertext || tag}）写进文件。GCM 自带完整性校验，
 * 文件被改动会在解密时直接失败，不会吐出一段错误的 Cookie。</p>
 *
 * <p><b>密钥边界（务必知道）</b>：密钥由 APK 内固定口令经 SHA-256 派生。这只挡得住
 * 「随手打开文件看一眼」和「文件被同步/上传后泄露」，<b>挡不住</b>针对本应用的逆向
 * （口令在 APK 里，反编译就能拿到）。定位是「防误读」而不是「防专业攻击」——
 * 真要更强的保护，得让用户设口令，那就与「重装后一键恢复」的目标冲突了。</p>
 *
 * <p><b>兼容</b>：旧版本导出的明文备份仍可读取（见 {@link CookieFileFormat#parse}），
 * 只是下次导出会写成加密格式。</p>
 */
public final class CookieCrypto {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    /** GCM 推荐的 IV 长度。 */
    private static final int IV_LEN = 12;
    /** 认证标签位数。 */
    private static final int TAG_BITS = 128;
    /**
     * 派生口令。改这个值会让所有旧加密备份失效 —— 只有在格式不兼容地升级时才改，
     * 并同步换掉 {@link CookieFileFormat#ENC_MARK} 的版本号。
     */
    private static final String PASSPHRASE = "163MusicPlus/cookie-backup/v1/2026-12-12";

    private static byte[] sKey;

    private CookieCrypto() {
    }

    /** 256 位密钥：SHA-256(口令)。延迟初始化，避免类加载时做不必要的摘要。 */
    private static synchronized byte[] key() {
        if (sKey == null) {
            try {
                sKey = MessageDigest.getInstance("SHA-256").digest(PASSPHRASE.getBytes(UTF8));
            } catch (Exception e) {
                // SHA-256 是 JDK 必备算法，走到这里说明运行环境异常
                throw new IllegalStateException("无法初始化 Cookie 加密密钥", e);
            }
        }
        return sKey;
    }

    /**
     * 加密 Cookie。
     *
     * @param plain 原始 Cookie（调用方保证非空）
     * @return base64（IV || 密文+tag）；失败返回 null
     */
    public static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(), "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plain.getBytes(UTF8));
            byte[] out = new byte[IV_LEN + body.length];
            System.arraycopy(iv, 0, out, 0, IV_LEN);
            System.arraycopy(body, 0, out, IV_LEN, body.length);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            MusicLog.w("CookieCrypto", "加密失败: " + e);
            return null;
        }
    }

    /**
     * 解密 Cookie。
     *
     * @param payload {@link #encrypt} 的输出（可含换行，内部会先清掉空白）
     * @return 原始 Cookie；密钥不符、内容被改、格式损坏时返回 null
     */
    public static String decrypt(String payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        try {
            byte[] all = Base64.decode(payload.replaceAll("\\s+", ""), Base64.DEFAULT);
            if (all.length <= IV_LEN) {
                return null;
            }
            byte[] iv = new byte[IV_LEN];
            System.arraycopy(all, 0, iv, 0, IV_LEN);
            byte[] body = new byte[all.length - IV_LEN];
            System.arraycopy(all, IV_LEN, body, 0, body.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(), "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(body), UTF8);
        } catch (Exception e) {
            // GCM 校验失败也走这里：宁可当作读不出来，也不要把错误的凭证填进登录态
            MusicLog.w("CookieCrypto", "解密失败: " + e.getClass().getSimpleName());
            return null;
        }
    }
}
