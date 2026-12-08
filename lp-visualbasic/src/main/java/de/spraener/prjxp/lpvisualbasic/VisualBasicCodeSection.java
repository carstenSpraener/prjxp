package de.spraener.prjxp.lpvisualbasic;

public enum VisualBasicCodeSection {
    UNKNOWN("unknown"), IMPORTS("imports"), METHOD_DOC("methodDoc"),
    METHOD("method"), CLASS_FRAME("classFrame");

    private final String name;
    VisualBasicCodeSection(String name) { this.name = name; }
    public String getName() { return name; }

    public static VisualBasicCodeSection fromName(String name) {
        if (name == null) return UNKNOWN;
        for (VisualBasicCodeSection s : values()) {
            if (s.getName().equals(name)) return s;
        }
        return UNKNOWN;
    }
}
