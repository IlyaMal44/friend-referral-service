package org.friendreferral.service;

import java.security.SecureRandom;

public final class ReferralCodeGenerator {
    static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();
    static final int LENGTH = 8;

    private final SecureRandom random = new SecureRandom();

    public String next() {
        char[] chars = new char[LENGTH];
        for (int index = 0; index < chars.length; index++) {
            chars[index] = ALPHABET[random.nextInt(ALPHABET.length)];
        }
        return new String(chars);
    }
}
