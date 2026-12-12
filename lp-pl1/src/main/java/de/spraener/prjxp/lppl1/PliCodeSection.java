package de.spraener.prjxp.lppl1;

/**
 * The {@code pl1_code_section} metadata values stamped onto PL/I chunks.
 *
 * <p>Frames ({@code header}, top-level {@code procedure}) contain only the lines outside their
 * members; members (nested {@code procedure}, {@code label}) own their exact line ranges.
 * Together they tile the file without duplication. {@code rawFile} is the fallback for files
 * without a recognisable procedure structure.
 */
public enum PliCodeSection {
    HEADER("header"),
    PROCEDURE("procedure"),
    LABEL("label"),
    RAW_FILE("rawFile");

    public static final String METADATA_KEY = "pl1_code_section";

    private final String name;

    PliCodeSection(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    /** Linear lookup; unknown values map to {@link #RAW_FILE} (defensive). */
    public static PliCodeSection fromName(String name) {
        for (PliCodeSection section : values()) {
            if (section.name.equals(name)) {
                return section;
            }
        }
        return RAW_FILE;
    }
}
