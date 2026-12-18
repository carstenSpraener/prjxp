package de.spraener.prjxp.mcp.hub;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.chat.KIChatProvider;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.docpipe.DocPipeManifestWriter;
import de.spraener.prjxp.docpipe.DocPipeRunException;
import de.spraener.prjxp.docpipe.DocPipeRunner;
import de.spraener.prjxp.docpipe.config.JobCreationService;
import de.spraener.prjxp.docpipe.model.DPContentCreation;
import de.spraener.prjxp.docpipe.model.DPJob;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Hub-side DocPipe integration: after a root pipeline run finishes, generates documentation for
 * the project (if it has .dp/ configuration) and schedules a document-embedding retrigger run.
 * DocPipe failures are NON-FATAL: the project still becomes READY (the code index is complete);
 * whatever documents were produced are embedded.
 */
@Component
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocPipePipelineListener implements PipelineListener {

    private static final Logger log = LoggerFactory.getLogger(DocPipePipelineListener.class);

    private final JobCreationService jobCreationService;
    private final DocPipeRunner docPipeRunner;
    private final HubProjectRegistry registry;
    private final ObjectMapper objectMapper;
    private final KIChatProvider chatProvider;

    @Override
    public void onPipelineStart(PipelineOrchestrator orchestrator, String projectName, PipelineRun run) {
        // no-op: DocPipe acts on finished root runs only (the ledger prevents re-runs in retriggers)
    }

    @Override
    public void onPipelineFinished(PipelineOrchestrator orchestrator, String projectName, PipelineRun run) {
        ProjectDefinition def = registry.definitionOf(projectName);
        if (def == null) { return; }

        // Opt-in: the project must have .dp/ configuration (DocPipe's own convention).
        List<DPJob> jobs;
        try {
            jobs = jobCreationService.readJobs(Optional.of(def)).toList();
        } catch (IOException e) {
            log.warn("DocPipe: could not read .dp/ configuration for '{}': {} — skipping", projectName, e.getMessage());
            return;
        }
        if (jobs.isEmpty()) { return; }

        // Preflight: never start a run whose documents cannot be generated. A missing chat model
        // or an unresolved ${...} placeholder would otherwise fail every single document, leave
        // the project in the DOCPIPE phase and bury the real cause in the log.
        List<String> problems = modelProblems(jobs);
        if (!problems.isEmpty()) {
            log.warn("DocPipe skipped for '{}': {}. Add the missing prjxp.chatModels entries (and define the "
                    + "referenced environment variables) to generate documentation.", projectName, String.join("; ", problems));
            return;
        }

        registry.setReindexStatus(projectName, ReindexStatus.DOCPIPE);
        registry.setReindexProgress(projectName, 0);

        log.info("DocPipe for '{}' started", projectName);
        boolean docPipeOk = true;
        try {
            docPipeRunner.runForProject(def);   // inline, synchronous (own thread pool)
        } catch (DocPipeRunException e) {
            docPipeOk = false;
            log.warn("DocPipe run for '{}' failed (non-fatal): {}", projectName, e.getMessage());
        } catch (Exception e) {
            docPipeOk = false;
            log.warn("DocPipe run for '{}' failed (non-fatal): {}", projectName, e.toString());
        }

        Path manifest = Path.of(def.getRootDir()).resolve(DocPipeManifestWriter.MANIFEST_RELATIVE_PATH);
        if (Files.isRegularFile(manifest)) {
            orchestrator.scheduleEmbedding(projectName, new ManifestDocumentSource(manifest, objectMapper));
        } else if (!docPipeOk) {
            log.warn("DocPipe for '{}' produced no manifest — document embedding skipped", projectName);
        }
    }

    /**
     * Collects one problem per required stereotype that cannot be served by a configured chat
     * model. Empty when every stereotype resolves to a usable model.
     */
    private List<String> modelProblems(List<DPJob> jobs) {
        TreeSet<String> stereotypes = jobs.stream()
                .flatMap(job -> job.getContentCreationList() == null
                        ? Stream.<DPContentCreation>empty()
                        : job.getContentCreationList().stream())
                .map(DPContentCreation::getStereotype)
                .filter(Objects::nonNull)
                .collect(TreeSet::new, TreeSet::add, TreeSet::addAll);

        List<String> problems = new ArrayList<>();
        for (String stereotype : stereotypes) {
            chatProvider.unavailabilityReason(stereotype).ifPresent(problems::add);
        }
        return problems;
    }
}
