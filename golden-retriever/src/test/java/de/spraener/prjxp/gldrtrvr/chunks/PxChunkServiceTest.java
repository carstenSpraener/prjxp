package de.spraener.prjxp.gldrtrvr.chunks;

import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PxChunkServiceTest {

    /** Minimal in-memory PxChunkDao backed by a Map — no Spring, no Lucene. */
    private static PxChunkDao inMemoryDao(String projectName, boolean isDefault, PxChunk... chunks) {
        Map<String, List<PxChunk>> db = new HashMap<>();
        for (PxChunk c : chunks) {
            db.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(c);
        }
        PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
        ref.setProjectName(projectName);
        ref.setDefault(isDefault);
        return new PxChunkDao() {
            @Override
            public PrjXPEmbeddingStoreReference getStoreReference() {
                return ref;
            }

            @Override
            public List<PxChunk> findById(String id) {
                return db.getOrDefault(id, List.of());
            }

            @Override
            public List<PxChunk> findByMetaData(Map<String, String> metaData) {
                return List.of();
            }

            @Override
            public List<PxChunk> findRelevant(String question, int maxResults, double minScore) {
                return List.of();
            }

            @Override
            public Stream<PxChunk> findAll() {
                return db.values().stream().flatMap(List::stream);
            }
        };
    }

    private static PrjXPConfig configWithActiveProject(String name) {
        PrjXPConfig cfg = new PrjXPConfig();
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName(name);
        cfg.setActiveProject(name);
        cfg.setProjects(List.of(pd));
        return cfg;
    }

    private static PxChunk chunk(String id) {
        return PxChunk.create(c -> c.setId(id));
    }

    @Test
    void findByProjectNameAppliesPredicate() {
        PxChunk keep = chunk("a");
        PxChunk drop = chunk("b");
        PxChunkService service = new PxChunkService(
                new PxChunkDaoProvider(List.of(inMemoryDao("projA", false, keep, drop))),
                configWithActiveProject("projA"));

        List<PxChunk> result = service.findByPredicate("projA", c -> "a".equals(c.getId())).toList();

        assertThat(result).containsExactly(keep);
    }

    @Test
    void findByProjectNameWithoutMatchYieldsEmptyStream() {
        PxChunkService service = new PxChunkService(
                new PxChunkDaoProvider(List.of(inMemoryDao("projA", false, chunk("a")))),
                configWithActiveProject("projA"));

        assertThat(service.findByPredicate("projA", c -> false).toList()).isEmpty();
    }

    @Test
    void findByActiveProjectAppliesPredicate() {
        PxChunk keep = chunk("a");
        PxChunk drop = chunk("b");
        PxChunkService service = new PxChunkService(
                new PxChunkDaoProvider(List.of(inMemoryDao("projA", false, keep, drop))),
                configWithActiveProject("projA"));

        List<PxChunk> result = service.findByPredicate((Predicate<PxChunk>) c -> "b".equals(c.getId())).toList();

        assertThat(result).containsExactly(drop);
    }

    @Test
    void defaultProjectNameResolvesDefaultStore() {
        PxChunk keep = chunk("a");
        PxChunk drop = chunk("b");
        PxChunkService service = new PxChunkService(
                new PxChunkDaoProvider(List.of(inMemoryDao("someStore", true, keep, drop))),
                configWithActiveProject("projA"));

        List<PxChunk> result = service.findByPredicate("default", c -> "a".equals(c.getId())).toList();

        assertThat(result).containsExactly(keep);
    }
}
