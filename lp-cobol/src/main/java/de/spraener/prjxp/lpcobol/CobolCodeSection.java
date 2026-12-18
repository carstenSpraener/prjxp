package de.spraener.prjxp.lpcobol;

/**
 * The {@code cobol_code_section} metadata values stamped onto COBOL chunks.
 *
 * <p>Frames ({@code program}, {@code copybook}, {@code bmsMapset}) contain only the lines
 * outside their members; members ({@code paragraph}, {@code record}, {@code copybookRecord},
 * {@code bmsMap}) own their exact line ranges. Together they tile the file without
 * duplication. {@code rawFile} is the fallback for files without a recognisable structure.
 */
public enum CobolCodeSection {
    PROGRAM("program"),
    PARAGRAPH("paragraph"),
    RECORD("record"),
    COPYBOOK("copybook"),
    COPYBOOK_RECORD("copybookRecord"),
    BMS_MAPSET("bmsMapset"),
    BMS_MAP("bmsMap"),
    RAW_FILE("rawFile");

    public static final String METADATA_KEY = "cobol_code_section";

    private final String name;

    CobolCodeSection(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    /** Linear lookup; unknown values map to {@link #RAW_FILE} (defensive). */
    public static CobolCodeSection fromName(String name) {
        for (CobolCodeSection section : values()) {
            if (section.name.equals(name)) {
                return section;
            }
        }
        return RAW_FILE;
    }
}
