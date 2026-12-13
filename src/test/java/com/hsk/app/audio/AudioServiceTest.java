package com.hsk.app.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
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
    void validatesClipKeysAndRejectsPathTraversal() throws Exception {
        Path clipsDir = tempDir.resolve("clips/rd");
        Files.createDirectories(clipsDir);
        Path mp3File = clipsDir.resolve("rd_43f595e23cb9fded.mp3");
        Files.write(mp3File, new byte[]{'I', 'D', '3', 0x04, 0x00});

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
                "abc123")));
        when(repo.findByClipKey("rd_traversal")).thenReturn(Optional.of(new AudioClipRecord(
                "rd_traversal",
                "reading",
                "bad",
                "bad1",
                "../../etc/passwd",
                "audio/mpeg",
                100,
                "tts",
                "deadbeef")));

        AudioService service = new AudioService(props, repo);

        assertTrue(service.isValidClipKey("rd_43f595e23cb9fded"));
        assertFalse(service.isValidClipKey("../secret"));
        assertFalse(service.isValidClipKey("BAD KEY!"));
        assertFalse(service.isValidClipKey("short"));

        Optional<ResolvedAudioClip> resolved = service.resolveClip("rd_43f595e23cb9fded");
        assertTrue(resolved.isPresent());
        assertEquals("audio/mpeg", resolved.get().mediaType().toString());
        assertEquals(250, resolved.get().durationMs());
        assertTrue(resolved.get().resource().exists());

        assertTrue(service.resolveClip("rd_traversal").isEmpty());
        assertTrue(service.resolveClip("../secret").isEmpty());
    }
}
