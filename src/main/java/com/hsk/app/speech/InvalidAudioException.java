package com.hsk.app.speech;

/**
 * Exception thrown when an uploaded WAV audio payload fails header, format, size, or duration checks.
 */
public class InvalidAudioException extends RuntimeException {

    /**
     * Constructs an invalid-audio exception with a clear validation reason.
     *
     * @param message descriptive validation failure message
     */
    public InvalidAudioException(String message) {
        super(message);
    }
}
