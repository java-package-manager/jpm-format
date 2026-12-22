package dev.jpm.format.nullness;

/**
 * What is known about whether a value is {@code null}.
 */
public enum Null {
    /**
     * It is {@code null}.
     */
    NULL,
    /**
     * It is not {@code null}.
     */
    NON_NULL,
    /**
     * It may be {@code null}: an annotation says so.
     */
    MAYBE,
    /**
     * Nothing is known, and nothing is reported.
     */
    UNKNOWN
}
