package de.spraener.prjxp.common.embedding;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.model.IndexEmbeddingMeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * Reads/writes {@code index-meta-<project>.json} next to the Lucene index (same directory as the
 * semantic-graph sidecar). Not a Spring bean on purpose: it only needs a path, so the hub registry
 * and the tibed CLI share it without new constructor dependencies.
 *
 * <p>Failures never propagate: a missing or broken meta file means "unknown", which the guard
 * treats as a warning rather than an error (upgrading must not lock every existing project).
 */
public class IndexMetaStore {

    private static final Logger log = LoggerFactory.getLogger(IndexMetaStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path directory;

    /** Resolves the meta directory from the Lucene index path (its parent). */
    public IndexMetaStore(Path indexPath) {
        Path absolute = indexPath.toAbsolutePath().normalize();
        this.directory = absolute.getParent() == null ? absolute : absolute.getParent();
    }

    public static IndexMetaStore forConfig(PrjXPConfig cfg) {
        return new IndexMetaStore(Path.of(cfg.getEmbeddingStoreLucene().getIndexPath()));
    }

    public Path pathOf(String project) {
        return directory.resolve("index-meta-" + project + ".json");
    }

    public Optional<IndexEmbeddingMeta> read(String project) {
        Path path = pathOf(project);
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(MAPPER.readValue(path.toFile(), IndexEmbeddingMeta.class));
        } catch (Exception e) {
            log.warn("Unreadable embedding meta {} — treating the index model as unknown: {}", path, e.toString());
            return Optional.empty();
        }
    }

    /** Writes the meta atomically (.tmp -> move). A failed write is logged, never thrown. */
    public void write(String project, IndexEmbeddingMeta meta) {
        Path target = pathOf(project);
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.createDirectories(directory);
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), meta);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.warn("Could not write embedding meta {}: {}", target, e.toString());
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    public void delete(String project) {
        try {
            Files.deleteIfExists(pathOf(project));
        } catch (IOException e) {
            log.warn("Could not delete embedding meta for '{}': {}", project, e.toString());
        }
    }
}
