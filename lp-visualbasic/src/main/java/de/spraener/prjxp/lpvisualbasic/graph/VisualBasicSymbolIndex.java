package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicField;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * The deterministic symbol index of one run: all types and members of the scanned files,
 * merged and sorted, query-able by the edge resolvers of Phases 03/04.
 *
 * <p>Input order is irrelevant: sources are sorted by project-relative file (then original
 * {@code process} order) before indexing. Types with a duplicate id (a {@code Partial Class}
 * spread over several files, or two files declaring the same type) are merged — the first
 * declaration keeps its identity and {@code relFile}, member and field lists are concatenated.
 * Members with a duplicate node id are real duplicates: the first is kept, the later ones are
 * dropped with a {@code log.fine}.
 */
public final class VisualBasicSymbolIndex {

    private static final Logger log = Logger.getLogger(VisualBasicSymbolIndex.class.getName());

    private final List<VisualBasicTypeEntry> types;
    private final List<VisualBasicMemberEntry> members;
    private final Map<String, List<VisualBasicMemberEntry>> membersByTypeId;
    private final Map<String, List<VisualBasicMemberEntry>> membersBySimpleName;
    private final Map<String, List<VisualBasicTypeEntry>> typesBySimpleName;
    private final Map<String, Map<String, String>> fieldsByTypeId;
    private final Map<String, VisualBasicTypeEntry> typeById;
    private final Map<String, VisualBasicFileModel> modelsByRelFile;
    private final VisualBasicProjectHints hints;

    private VisualBasicSymbolIndex(
            List<VisualBasicTypeEntry> types,
            List<VisualBasicMemberEntry> members,
            Map<String, List<VisualBasicMemberEntry>> membersByTypeId,
            Map<String, List<VisualBasicMemberEntry>> membersBySimpleName,
            Map<String, List<VisualBasicTypeEntry>> typesBySimpleName,
            Map<String, Map<String, String>> fieldsByTypeId,
            Map<String, VisualBasicTypeEntry> typeById,
            Map<String, VisualBasicFileModel> modelsByRelFile,
            VisualBasicProjectHints hints) {
        this.types = types;
        this.members = members;
        this.membersByTypeId = membersByTypeId;
        this.membersBySimpleName = membersBySimpleName;
        this.typesBySimpleName = typesBySimpleName;
        this.fieldsByTypeId = fieldsByTypeId;
        this.typeById = typeById;
        this.modelsByRelFile = modelsByRelFile;
        this.hints = hints;
    }

    /**
     * Builds the index from the collected per-file models without project hints.
     *
     * @param models   the scanned models; {@code models[i]} belongs to {@code relFiles[i]}
     * @param relFiles the project-relative file of each model
     */
    public static VisualBasicSymbolIndex of(List<VisualBasicFileModel> models, List<String> relFiles) {
        return of(models, relFiles, VisualBasicProjectHints.empty());
    }

    /**
     * Builds the index from the collected per-file models.
     *
     * <p>Input order is irrelevant; the output order is defined by the class contract (types by
     * id, members by node id).
     *
     * @param models   the scanned models; {@code models[i]} belongs to {@code relFiles[i]}
     * @param relFiles the project-relative file of each model
     * @param hints    the advisory project hints (carried along, never influence node ids)
     */
    public static VisualBasicSymbolIndex of(
            List<VisualBasicFileModel> models, List<String> relFiles, VisualBasicProjectHints hints) {
        int size = Math.min(models.size(), relFiles.size());
        List<SourceFile> sources = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            sources.add(new SourceFile(models.get(i), relFiles.get(i), i));
        }
        sources.sort(Comparator.comparing(SourceFile::relFile).thenComparingInt(SourceFile::order));

        // the scanned model per project-relative file (first declaration wins on a duplicate path)
        Map<String, VisualBasicFileModel> modelsByRelFile = new LinkedHashMap<>();
        for (SourceFile source : sources) {
            modelsByRelFile.putIfAbsent(source.relFile(), source.model());
        }

        // group the type entries by id, keeping the deterministic (relFile, declaration) order
        Map<String, List<VisualBasicTypeEntry>> entriesById = new LinkedHashMap<>();
        for (SourceFile source : sources) {
            for (VisualBasicType type : source.model().types()) {
                entriesById.computeIfAbsent(type.id(), k -> new ArrayList<>())
                        .add(new VisualBasicTypeEntry(type, source.relFile()));
            }
        }

        List<VisualBasicTypeEntry> mergedTypes = new ArrayList<>();
        List<VisualBasicMemberEntry> rawMembers = new ArrayList<>();
        for (List<VisualBasicTypeEntry> entries : entriesById.values()) {
            VisualBasicTypeEntry first = entries.get(0);
            VisualBasicType base = first.type();
            List<VisualBasicField> fields = new ArrayList<>();
            List<VisualBasicMember> memberList = new ArrayList<>();
            List<String> memberRelFiles = new ArrayList<>();
            for (VisualBasicTypeEntry entry : entries) {
                fields.addAll(entry.type().fields());
                for (VisualBasicMember member : entry.type().members()) {
                    memberList.add(member);
                    memberRelFiles.add(entry.relFile());
                }
            }
            VisualBasicType mergedType = entries.size() == 1
                    ? base
                    : new VisualBasicType(base.name(), base.id(), base.kind(), base.startLine(), base.endLine(),
                            base.inherits(), base.implementsTypes(), fields, memberList);
            mergedTypes.add(new VisualBasicTypeEntry(mergedType, first.relFile()));
            for (int i = 0; i < memberList.size(); i++) {
                rawMembers.add(new VisualBasicMemberEntry(memberList.get(i), base.id(), memberRelFiles.get(i)));
            }
        }

        // a duplicate member node id is a real duplicate: keep the first, drop the later ones
        Map<String, VisualBasicMemberEntry> memberByNodeId = new LinkedHashMap<>();
        for (VisualBasicMemberEntry entry : rawMembers) {
            if (memberByNodeId.putIfAbsent(entry.nodeId(), entry) != null) {
                log.fine("Dropping duplicate member node id " + entry.nodeId() + " (file " + entry.relFile() + ")");
            }
        }

        List<VisualBasicTypeEntry> sortedTypes = new ArrayList<>(mergedTypes);
        sortedTypes.sort(Comparator.comparing(entry -> entry.type().id()));
        List<VisualBasicMemberEntry> sortedMembers = new ArrayList<>(memberByNodeId.values());
        sortedMembers.sort(Comparator.comparing(VisualBasicMemberEntry::nodeId));

        Map<String, List<VisualBasicMemberEntry>> membersByTypeId = new LinkedHashMap<>();
        Map<String, List<VisualBasicMemberEntry>> membersBySimpleName = new LinkedHashMap<>();
        for (VisualBasicMemberEntry entry : sortedMembers) {
            membersByTypeId.computeIfAbsent(entry.typeId(), k -> new ArrayList<>()).add(entry);
            membersBySimpleName
                    .computeIfAbsent(entry.member().name().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                    .add(entry);
        }

        Map<String, List<VisualBasicTypeEntry>> typesBySimpleName = new LinkedHashMap<>();
        Map<String, Map<String, String>> fieldsByTypeId = new LinkedHashMap<>();
        Map<String, VisualBasicTypeEntry> typeById = new LinkedHashMap<>();
        for (VisualBasicTypeEntry entry : sortedTypes) {
            typesBySimpleName
                    .computeIfAbsent(entry.type().name().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                    .add(entry);
            Map<String, String> fieldMap = new LinkedHashMap<>();
            for (VisualBasicField field : entry.type().fields()) {
                fieldMap.put(field.name().toLowerCase(Locale.ROOT), field.typeName());
            }
            fieldsByTypeId.put(entry.type().id(), fieldMap);
            typeById.putIfAbsent(entry.type().id(), entry);
        }

        return new VisualBasicSymbolIndex(sortedTypes, sortedMembers, membersByTypeId, membersBySimpleName,
                typesBySimpleName, fieldsByTypeId, typeById, modelsByRelFile, hints);
    }

    /** The types, sorted by type id. */
    public List<VisualBasicTypeEntry> types() {
        return types;
    }

    /** The members, sorted by node id. */
    public List<VisualBasicMemberEntry> members() {
        return members;
    }

    /** Members grouped by owning type id (values in node-id order). */
    public Map<String, List<VisualBasicMemberEntry>> membersByTypeId() {
        return membersByTypeId;
    }

    /** Members grouped by lowercase member name (values in node-id order). */
    public Map<String, List<VisualBasicMemberEntry>> membersBySimpleName() {
        return membersBySimpleName;
    }

    /** Types grouped by lowercase type name (values in type-id order). */
    public Map<String, List<VisualBasicTypeEntry>> typesBySimpleName() {
        return typesBySimpleName;
    }

    /** Fields grouped by type id; the inner map is lowercase field name to raw type text. */
    public Map<String, Map<String, String>> fieldsByTypeId() {
        return fieldsByTypeId;
    }

    /** The type with the given id, if any. */
    public Optional<VisualBasicTypeEntry> typeById(String id) {
        return Optional.ofNullable(typeById.get(id));
    }

    /** The scanned model of the file with the given project-relative path, if any. */
    public Optional<VisualBasicFileModel> modelByRelFile(String relFile) {
        return Optional.ofNullable(modelsByRelFile.get(relFile));
    }

    /** The advisory project hints of the run. */
    public VisualBasicProjectHints hints() {
        return hints;
    }

    /** A scanned model paired with its project-relative file and original {@code process} order. */
    private record SourceFile(VisualBasicFileModel model, String relFile, int order) {
    }
}
