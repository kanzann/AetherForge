package com.aetherforge.app;

import java.nio.charset.StandardCharsets;

/**
 * A small QR code generator: byte mode, error-correction level L, versions 1 to 5 (up to
 * 106 bytes), which is plenty for a local web address. Returns the modules as a square
 * grid; true means a dark module.
 */
final class QrCode {
    // Per version 1..5 at level L: total data codewords, error-correction codewords (one block each).
    private static final int[] DATA = {19, 34, 55, 80, 108};
    private static final int[] ECC = {7, 10, 15, 20, 26};

    private QrCode() { }

    static boolean[][] encode(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        int version = 0;
        for (int v = 1; v <= 5; v++) if (bytes.length + 2 <= DATA[v - 1]) { version = v; break; }
        if (version == 0) return null;
        int dataCount = DATA[version - 1], eccCount = ECC[version - 1];

        // Mode indicator (0100 = bytes), 8-bit length, the data, a terminator, then padding.
        int[] data = new int[dataCount];
        long bitBuffer = 0;
        int bitLength = 0, index = 0;
        int[] stream = new int[bytes.length + 2];
        // Build as a bit string directly into codewords.
        StringBuilder bits = new StringBuilder();
        bits.append("0100");
        for (int i = 7; i >= 0; i--) bits.append((bytes.length >> i) & 1);
        for (byte b : bytes) for (int i = 7; i >= 0; i--) bits.append((b >> i) & 1);
        int capacity = dataCount * 8;
        for (int i = 0; i < 4 && bits.length() < capacity; i++) bits.append('0');
        while (bits.length() % 8 != 0) bits.append('0');
        for (int i = 0; i < bits.length(); i += 8) data[index++] = Integer.parseInt(bits.substring(i, i + 8), 2);
        for (int pad = 0xEC; index < dataCount; pad ^= 0xEC ^ 0x11) data[index++] = pad;

        int[] ecc = reedSolomon(data, eccCount);
        int[] all = new int[dataCount + eccCount];
        System.arraycopy(data, 0, all, 0, dataCount);
        System.arraycopy(ecc, 0, all, dataCount, eccCount);

        int size = 17 + 4 * version;
        boolean[][] dark = new boolean[size][size], fixed = new boolean[size][size];
        finder(dark, fixed, 0, 0);
        finder(dark, fixed, size - 7, 0);
        finder(dark, fixed, 0, size - 7);
        // Timing patterns.
        for (int i = 8; i < size - 8; i++) {
            dark[6][i] = i % 2 == 0; fixed[6][i] = true;
            dark[i][6] = i % 2 == 0; fixed[i][6] = true;
        }
        // One alignment pattern for versions 2 and up, centred four modules in from the corner.
        if (version >= 2) {
            int centre = size - 7;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                dark[centre + dy][centre + dx] = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                fixed[centre + dy][centre + dx] = true;
            }
        }
        // Reserve the format areas and place the always-dark module.
        for (int i = 0; i < 9; i++) { fixed[8][i] = true; fixed[i][8] = true; }
        for (int i = 0; i < 8; i++) { fixed[8][size - 1 - i] = true; fixed[size - 1 - i][8] = true; }
        dark[size - 8][8] = true;

        // Data, zig-zagging up and down in two-module columns from the bottom right.
        int bit = 0, total = all.length * 8;
        boolean upward = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5; // skip the vertical timing column
            for (int step = 0; step < size; step++) {
                int y = upward ? size - 1 - step : step;
                for (int k = 0; k < 2; k++) {
                    int x = right - k;
                    if (fixed[y][x]) continue;
                    boolean value = bit < total && ((all[bit >> 3] >> (7 - (bit & 7))) & 1) == 1;
                    bit++;
                    // Mask pattern 0: flip where (row + column) is even.
                    dark[y][x] = value ^ ((y + x) % 2 == 0);
                }
            }
            upward = !upward;
        }

        // Format information: level L (01) with mask 0 (000), protected by a BCH code.
        int format = (0b01 << 3);
        int remainder = format;
        for (int i = 0; i < 10; i++) remainder = (remainder << 1) ^ (((remainder >> 9) & 1) * 0x537);
        int formatBits = ((format << 10) | (remainder & 0x3FF)) ^ 0x5412;
        for (int i = 0; i <= 5; i++) dark[i][8] = bitAt(formatBits, i);
        dark[7][8] = bitAt(formatBits, 6);
        dark[8][8] = bitAt(formatBits, 7);
        dark[8][7] = bitAt(formatBits, 8);
        for (int i = 9; i < 15; i++) dark[8][14 - i] = bitAt(formatBits, i);
        for (int i = 0; i < 8; i++) dark[8][size - 1 - i] = bitAt(formatBits, i);
        for (int i = 8; i < 15; i++) dark[size - 15 + i][8] = bitAt(formatBits, i);
        dark[size - 8][8] = true;
        return dark;
    }

    private static boolean bitAt(int value, int index) { return ((value >> index) & 1) == 1; }

    private static void finder(boolean[][] dark, boolean[][] fixed, int left, int top) {
        int size = dark.length;
        for (int dy = -1; dy <= 7; dy++) for (int dx = -1; dx <= 7; dx++) {
            int x = left + dx, y = top + dy;
            if (x < 0 || y < 0 || x >= size || y >= size) continue;
            boolean inside = dx >= 0 && dx <= 6 && dy >= 0 && dy <= 6;
            boolean ring = inside && (dx == 0 || dx == 6 || dy == 0 || dy == 6);
            boolean core = dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4;
            dark[y][x] = ring || core;
            fixed[y][x] = true;
        }
    }

    /** Error-correction codewords for the data, over GF(256) with the QR polynomial. */
    static int[] reedSolomon(int[] data, int degree) {
        int[] exp = new int[512], log = new int[256];
        int x = 1;
        for (int i = 0; i < 255; i++) {
            exp[i] = x; log[x] = i;
            x <<= 1;
            if (x >= 256) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) exp[i] = exp[i - 255];
        // Generator polynomial: (x - a^0)(x - a^1)...(x - a^(degree-1)).
        int[] generator = new int[degree + 1];
        generator[0] = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = i + 1; j >= 1; j--) {
                int scaled = generator[j] == 0 ? 0 : exp[log[generator[j]] + i];
                generator[j] = generator[j - 1] ^ scaled;
            }
            generator[0] = generator[0] == 0 ? 0 : exp[log[generator[0]] + i];
        }
        // generator[k] is the coefficient of x^k; division uses it from the top down.
        int[] remainder = new int[degree];
        for (int value : data) {
            int factor = value ^ remainder[0];
            System.arraycopy(remainder, 1, remainder, 0, degree - 1);
            remainder[degree - 1] = 0;
            if (factor != 0) for (int i = 0; i < degree; i++) {
                int coefficient = generator[degree - 1 - i];
                if (coefficient != 0) remainder[i] ^= exp[log[coefficient] + log[factor]];
            }
        }
        return remainder;
    }
}
