package com.termux.x11.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

public class ProfileStoreTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void saveAndLoadRoundTrip() throws IOException {
        ProfileStore store = new ProfileStore(tmp.newFolder("profiles"));
        Properties p = new Properties();
        p.setProperty("framePacing", "vsync");
        p.setProperty("fpsLimit", "30");
        store.save("gaming", p);

        Properties loaded = store.load("gaming");
        assertEquals("vsync", loaded.getProperty("framePacing"));
        assertEquals("30", loaded.getProperty("fpsLimit"));
    }

    @Test
    public void loadOfMissingProfileIsEmpty() throws IOException {
        ProfileStore store = new ProfileStore(tmp.newFolder("profiles"));
        assertTrue(store.load("nothing").isEmpty());
    }

    @Test
    public void listIsSortedAndStripsSuffix() throws IOException {
        ProfileStore store = new ProfileStore(tmp.newFolder("profiles"));
        store.save("zeta", new Properties());
        store.save("alpha", new Properties());
        store.save("mid", new Properties());
        // Unrelated files must not show up.
        //noinspection ResultOfMethodCallIgnored
        new File(store.getDirectory(), "notes.txt").createNewFile();

        assertEquals(3, store.list().size());
        assertEquals("alpha", store.list().get(0));
        assertEquals("mid", store.list().get(1));
        assertEquals("zeta", store.list().get(2));
    }

    @Test
    public void deleteRemovesProfile() throws IOException {
        ProfileStore store = new ProfileStore(tmp.newFolder("profiles"));
        store.save("doomed", new Properties());
        assertTrue(store.delete("doomed"));
        assertFalse(store.exists("doomed"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidNamesAreRejectedOnSave() throws IOException {
        ProfileStore store = new ProfileStore(tmp.newFolder("profiles"));
        assertFalse(ProfileStore.isValidName("../escape"));
        assertFalse(ProfileStore.isValidName(""));
        store.save("../escape", new Properties());
    }

    @Test
    public void validNamesAcceptLettersDigitsSpacesAndBrackets() {
        assertTrue(ProfileStore.isValidName("My Session (2)"));
        assertTrue(ProfileStore.isValidName("gaming_144fps"));
        assertTrue(ProfileStore.isValidName("dev-env"));
    }

    @Test
    public void captureKeepsOnlyKnownKeys() {
        Map<String, String> source = new HashMap<>();
        source.put("framePacing", "auto");
        source.put("renderScale", "85");
        source.put("notCapturable", "value");

        Properties captured = ProfileStore.capture(source);
        assertEquals("auto", captured.getProperty("framePacing"));
        assertEquals("85", captured.getProperty("renderScale"));
        assertNull(captured.getProperty("notCapturable"));
        assertTrue(captured.size() == 2);
    }

    @Test
    public void captureOfNullSourceIsEmpty() {
        assertTrue(ProfileStore.capture(null).isEmpty());
    }
}
