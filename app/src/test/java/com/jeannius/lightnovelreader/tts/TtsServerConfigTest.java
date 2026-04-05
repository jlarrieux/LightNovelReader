package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;

import org.junit.Test;

public class TtsServerConfigTest {

    @Test
    public void isPrivateHost_localhost() {
        assertTrue(TtsServerConfig.isPrivateHost("localhost"));
        assertTrue(TtsServerConfig.isPrivateHost("127.0.0.1"));
    }

    @Test
    public void isPrivateHost_rfc1918Addresses() {
        assertTrue(TtsServerConfig.isPrivateHost("10.0.100.1"));
        assertTrue(TtsServerConfig.isPrivateHost("192.168.1.252"));
        assertTrue(TtsServerConfig.isPrivateHost("172.16.0.1"));
    }

    @Test
    public void isPrivateHost_publicIpRejected() {
        assertFalse(TtsServerConfig.isPrivateHost("8.8.8.8"));
        assertFalse(TtsServerConfig.isPrivateHost("1.1.1.1"));
        assertFalse(TtsServerConfig.isPrivateHost("203.0.113.1"));
    }

    @Test
    public void isPrivateHost_invalidHostRejected() {
        assertFalse(TtsServerConfig.isPrivateHost("not-a-real-host.invalid"));
    }
}
