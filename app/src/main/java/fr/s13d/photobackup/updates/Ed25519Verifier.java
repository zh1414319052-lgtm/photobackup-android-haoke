/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Zero-dependency pure-Java RFC 8032 Ed25519 signature verifier.
 * Compatible with Android API 21+ and standard JVM unit tests.
 */
public final class Ed25519Verifier
{
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.ONE.shiftLeft(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger TWO_D = D.shiftLeft(1).mod(P);
    private static final BigInteger SQRT_M1 = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    private static final BigInteger P_MINUS_5_DIV_8 = P.subtract(BigInteger.valueOf(5)).shiftRight(3);

    private static final ExtPoint BASE_POINT;
    private static final ExtPoint IDENTITY = new ExtPoint(
            BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);

    static
    {
        BigInteger by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P);
        BigInteger bx = recoverX(by, 0);
        if (bx == null)
        {
            throw new ExceptionInInitializerError("Failed to initialize Ed25519 base point");
        }
        BASE_POINT = new ExtPoint(bx, by, BigInteger.ONE, bx.multiply(by).mod(P));
    }

    private Ed25519Verifier()
    {
    }

    /**
     * Verifies an RFC 8032 Ed25519 signature over exact message bytes.
     * Enforces canonical scalar S < L and canonical point encodings for R and A.
     */
    public static boolean verify(byte[] publicKey, byte[] message, byte[] signature)
    {
        if (publicKey == null || message == null || signature == null)
        {
            return false;
        }
        if (publicKey.length != 32 || signature.length != 64)
        {
            return false;
        }

        ExtPoint aPoint = decodePoint(publicKey);
        if (aPoint == null)
        {
            return false;
        }

        byte[] rBytes = new byte[32];
        byte[] sBytes = new byte[32];
        System.arraycopy(signature, 0, rBytes, 0, 32);
        System.arraycopy(signature, 32, sBytes, 0, 32);

        BigInteger s = decodeLittleEndian(sBytes);
        if (s.signum() < 0 || s.compareTo(L) >= 0)
        {
            return false;
        }

        ExtPoint rPoint = decodePoint(rBytes);
        if (rPoint == null)
        {
            return false;
        }

        byte[] digest;
        try
        {
            MessageDigest sha512 = MessageDigest.getInstance("SHA-512");
            sha512.update(rBytes);
            sha512.update(publicKey);
            sha512.update(message);
            digest = sha512.digest();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException("SHA-512 unavailable", e);
        }

        BigInteger k = decodeLittleEndian(digest).mod(L);
        ExtPoint lhs = scalarMult(s, BASE_POINT);
        ExtPoint rhs = pointAdd(rPoint, scalarMult(k, aPoint));
        return pointEquals(lhs, rhs);
    }

    private static BigInteger decodeLittleEndian(byte[] bytes)
    {
        byte[] reversed = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++)
        {
            reversed[i] = bytes[bytes.length - 1 - i];
        }
        return new BigInteger(1, reversed);
    }

    private static ExtPoint decodePoint(byte[] enc)
    {
        if (enc.length != 32)
        {
            return null;
        }
        int signBit = (enc[31] >>> 7) & 1;
        byte[] yBytes = new byte[32];
        System.arraycopy(enc, 0, yBytes, 0, 32);
        yBytes[31] = (byte) (yBytes[31] & 0x7F);

        BigInteger y = decodeLittleEndian(yBytes);
        if (y.compareTo(P) >= 0)
        {
            return null;
        }

        BigInteger x = recoverX(y, signBit);
        if (x == null)
        {
            return null;
        }
        return new ExtPoint(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private static BigInteger recoverX(BigInteger y, int signBit)
    {
        BigInteger y2 = y.multiply(y).mod(P);
        BigInteger u = y2.subtract(BigInteger.ONE).mod(P);
        BigInteger v = D.multiply(y2).add(BigInteger.ONE).mod(P);

        BigInteger v3 = v.multiply(v).mod(P).multiply(v).mod(P);
        BigInteger v7 = v3.multiply(v3).mod(P).multiply(v).mod(P);
        BigInteger uv3 = u.multiply(v3).mod(P);
        BigInteger uv7 = u.multiply(v7).mod(P);
        BigInteger x = uv3.multiply(uv7.modPow(P_MINUS_5_DIV_8, P)).mod(P);

        BigInteger vx2 = v.multiply(x).mod(P).multiply(x).mod(P);
        if (!vx2.equals(u))
        {
            if (vx2.equals(P.subtract(u).mod(P)))
            {
                x = x.multiply(SQRT_M1).mod(P);
            }
            else
            {
                return null;
            }
        }

        if (x.signum() == 0)
        {
            if (signBit == 1)
            {
                return null;
            }
            return BigInteger.ZERO;
        }

        if ((x.testBit(0) ? 1 : 0) != signBit)
        {
            x = P.subtract(x);
        }
        return x;
    }

    private static ExtPoint pointAdd(ExtPoint p1, ExtPoint p2)
    {
        BigInteger a = p1.y.subtract(p1.x).mod(P).multiply(p2.y.subtract(p2.x).mod(P)).mod(P);
        BigInteger b = p1.y.add(p1.x).mod(P).multiply(p2.y.add(p2.x).mod(P)).mod(P);
        BigInteger c = p1.t.multiply(TWO_D).mod(P).multiply(p2.t).mod(P);
        BigInteger d = p1.z.shiftLeft(1).mod(P).multiply(p2.z).mod(P);

        BigInteger e = b.subtract(a).mod(P);
        BigInteger f = d.subtract(c).mod(P);
        BigInteger g = d.add(c).mod(P);
        BigInteger h = b.add(a).mod(P);

        BigInteger x3 = e.multiply(f).mod(P);
        BigInteger y3 = g.multiply(h).mod(P);
        BigInteger t3 = e.multiply(h).mod(P);
        BigInteger z3 = f.multiply(g).mod(P);
        return new ExtPoint(x3, y3, z3, t3);
    }

    private static ExtPoint scalarMult(BigInteger scalar, ExtPoint point)
    {
        ExtPoint result = IDENTITY;
        ExtPoint addend = point;
        int bitLen = scalar.bitLength();
        for (int i = 0; i < bitLen; i++)
        {
            if (scalar.testBit(i))
            {
                result = pointAdd(result, addend);
            }
            addend = pointAdd(addend, addend);
        }
        return result;
    }

    private static boolean pointEquals(ExtPoint p1, ExtPoint p2)
    {
        BigInteger lhsX = p1.x.multiply(p2.z).mod(P);
        BigInteger rhsX = p2.x.multiply(p1.z).mod(P);
        if (!lhsX.equals(rhsX))
        {
            return false;
        }
        BigInteger lhsY = p1.y.multiply(p2.z).mod(P);
        BigInteger rhsY = p2.y.multiply(p1.z).mod(P);
        return lhsY.equals(rhsY);
    }

    private static final class ExtPoint
    {
        final BigInteger x;
        final BigInteger y;
        final BigInteger z;
        final BigInteger t;

        ExtPoint(BigInteger x, BigInteger y, BigInteger z, BigInteger t)
        {
            this.x = x;
            this.y = y;
            this.z = z;
            this.t = t;
        }
    }
}
