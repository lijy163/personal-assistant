package com.personal.assistant.module.auth.service;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SecondFactorTest{
    @Test void rfc6238(){
        byte[] seed="12345678901234567890".getBytes();
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",SecondFactor.base32(seed));
        assertEquals("287082",SecondFactor.otp(seed,1));
        assertEquals("081804",SecondFactor.otp(seed,1111111109L/30));
    }
}
