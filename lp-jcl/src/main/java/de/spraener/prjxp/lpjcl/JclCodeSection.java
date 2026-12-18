package de.spraener.prjxp.lpjcl;

/**
 * The {@code jcl_code_section} metadata values stamped onto JCL chunks.
 *
 * <p>Frames ({@code job}, {@code proc}) contain only the lines <em>outside</em> their steps
 * (the {@code JOB}/{@code PROC} card, {@code SET}/{@code JCLLIB}/{@code INCLUDE} lines and
 * comments); members ({@code step}, {@code procStep}) own their exact line ranges (the
 * {@code EXEC} line plus its {@code DD} lines and inline SYSIN payload). Together they tile
 * the file without duplication. {@code rawFile} is the fallback for files without a
 * recognisable container.
 */
public enum JclCodeSection {
    JOB("job"),
    STEP("step"),
    PROC("proc"),
    PROC_STEP("procStep"),
    RAW_FILE("rawFile");

    public static final String METADATA_KEY = "jcl_code_section";

    private final String name;

    JclCodeSection(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    /** Linear lookup; unknown values map to {@link #RAW_FILE} (defensive). */
    public static JclCodeSection fromName(String name) {
        for (JclCodeSection section : values()) {
            if (section.name.equals(name)) {
                return section;
            }
        }
        return RAW_FILE;
    }
}
