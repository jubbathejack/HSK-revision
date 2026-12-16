package com.hsk.app.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import com.hsk.app.audio.AudioService.AudioSpeed;
import com.hsk.app.audio.AudioService.ResolvedAudioClip;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AudioServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void validatesClipKeysSpeedsAndRejectsPathTraversal() throws Exception {
        Path clipsDir = tempDir.resolve("clips/rd");
        Files.createDirectories(clipsDir);
        Path mp3File = clipsDir.resolve("rd_43f595e23cb9fded.mp3");
        Path slowMp3File = clipsDir.resolve("rd_43f595e23cb9fded_slow.mp3");
        Files.write(mp3File, new byte[]{'I', 'D', '3', 0x04, 0x00});
        Files.write(slowMp3File, new byte[]{'I', 'D', '3', 0x04, 0x01, 0x02});

        AudioProperties props = new AudioProperties();
        props.setEnabled(true);
        props.setDirectory(tempDir.toString());

        AudioRepository repo = mock(AudioRepository.class);
        when(repo.findByClipKey("rd_43f595e23cb9fded")).thenReturn(Optional.of(new AudioClipRecord(
                "rd_43f595e23cb9fded",
                "reading",
                "还",
                "hai2",
                "clips/rd/rd_43f595e23cb9fded.mp3",
                "audio/mpeg",
                250,
                "tts",
                "abc123",
                "clips/rd/rd_43f595e23cb9fded_slow.mp3",
                340,
                "slowabc123",
                48000)));
        when(repo.findByClipKey("rd_d947ab02939e3034")).thenReturn(Optional.of(new AudioClipRecord(
                "rd_d947ab02939e3034",
                "reading",
                "还",
                "huan2",
                "clips/rd/rd_43f595e23cb9fded.mp3",
                "audio/mpeg",
                260,
                "tts",
                "abc124",
                null,
                null,
                null,
                48000)));
        when(repo.findByClipKey("rd_traversal")).thenReturn(Optional.of(new AudioClipRecord(
                "rd_traversal",
                "reading",
                "bad",
                "bad1",
                "../../etc/passwd",
                "audio/mpeg",
                100,
                "tts",
                "deadbeef",
                "../../etc/shadow",
                150,
                "deadbeef2",
                48000)));

        AudioService service = new AudioService(props, repo);

        assertTrue(service.isValidClipKey("rd_43f595e23cb9fded"));
        assertFalse(service.isValidClipKey("../secret"));
        assertFalse(service.isValidClipKey("BAD KEY!"));
        assertFalse(service.isValidClipKey("short"));

        assertEquals(Optional.of(AudioSpeed.NORMAL), service.parseSpeed(null));
        assertEquals(Optional.of(AudioSpeed.NORMAL), service.parseSpeed(""));
        assertEquals(Optional.of(AudioSpeed.NORMAL), service.parseSpeed("NORMAL"));
        assertEquals(Optional.of(AudioSpeed.SLOW), service.parseSpeed("slow"));
        assertEquals(Optional.of(AudioSpeed.SLOW), service.parseSpeed(" SLOW "));
        assertTrue(service.parseSpeed("fast").isEmpty());
        assertTrue(service.parseSpeed("../slow").isEmpty());

        Optional<ResolvedAudioClip> resolvedNormal = service.resolveClip("rd_43f595e23cb9fded");
        assertTrue(resolvedNormal.isPresent());
        assertEquals("audio/mpeg", resolvedNormal.get().mediaType().toString());
        assertEquals(250, resolvedNormal.get().durationMs());
        assertEquals("abc123", resolvedNormal.get().sha256());
        assertEquals(AudioSpeed.NORMAL, resolvedNormal.get().speed());
        assertTrue(resolvedNormal.get().resource().exists());

        Optional<ResolvedAudioClip> resolvedSlow = service.resolveClip("rd_43f595e23cb9fded", AudioSpeed.SLOW);
        assertTrue(resolvedSlow.isPresent());
        assertEquals("audio/mpeg", resolvedSlow.get().mediaType().toString());
        assertEquals(340, resolvedSlow.get().durationMs());
        assertEquals("slowabc123", resolvedSlow.get().sha256());
        assertEquals(AudioSpeed.SLOW, resolvedSlow.get().speed());
        assertTrue(resolvedSlow.get().resource().exists());

        assertTrue(service.resolveClip("rd_d947ab02939e3034", AudioSpeed.SLOW).isEmpty());
        assertTrue(service.resolveClip("rd_traversal", AudioSpeed.NORMAL).isEmpty());
        assertTrue(service.resolveClip("rd_traversal", AudioSpeed.SLOW).isEmpty());
        assertTrue(service.resolveClip("../secret", AudioSpeed.NORMAL).isEmpty());
    }
}
