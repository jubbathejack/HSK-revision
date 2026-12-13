package com.hsk.app.audio;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties controlling offline audio clip seeding and playback serving.
 */
@Component
@ConfigurationProperties(prefix = "hsk.audio")
public class AudioProperties {

    /**
     * Whether offline audio clip seeding and streaming endpoints are enabled.
     */
    private boolean enabled = true;

    /**
     * Filesystem directory containing {@code audio-manifest.json} and {@code clips/}.
     */
    private String directory = "data/audio";

    /**
     * Constructs the audio properties bean with default values.
     */
    public AudioProperties() {
        // Default constructor for Spring property binding.
    }

    /**
     * Returns whether offline audio support is enabled.
     *
     * @return {@code true} when enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets whether offline audio support is enabled.
     *
     * @param enabled enablement flag
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the configured filesystem root directory for generated audio clips.
     *
     * @return audio directory path
     */
    public String getDirectory() {
        return directory;
    }

    /**
     * Sets the filesystem root directory for generated audio clips.
     *
     * @param directory audio directory path
     */
    public void setDirectory(String directory) {
        this.directory = directory;
    }
}
