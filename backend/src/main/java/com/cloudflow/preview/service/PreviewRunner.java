package com.cloudflow.preview.service;

import com.cloudflow.deployment.config.DeploymentProperties;
import com.cloudflow.deployment.config.ScanProperties;
import com.cloudflow.deployment.domain.ScanStatus;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerSpec;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.DeploymentEndpoints;
import com.cloudflow.deployment.engine.DockerfileGenerator;
import com.cloudflow.deployment.engine.HealthChecker;
import com.cloudflow.deployment.engine.HealthProbe;
import com.cloudflow.deployment.engine.ImageScanner;
import com.cloudflow.deployment.engine.KubernetesPreviewRuntime;
import com.cloudflow.deployment.engine.RunningContainer;
import com.cloudflow.deployment.engine.ScanPolicy;
import com.cloudflow.deployment.engine.ScanResult;
import com.cloudflow.deployment.engine.SourceCheckout;
import com.cloudflow.deployment.engine.SourceFetcher;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.environment.domain.ConfigTemplate;
import com.cloudflow.environment.domain.DeploymentSettings;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.environment.service.VariableService;
import com.cloudflow.organization.service.OrganizationLookupService;
import com.cloudflow.preview.config.PreviewProperties;
import com.cloudflow.project.domain.AppType;
import com.cloudflow.project.domain.AppTypeDetector;
import com.cloudflow.project.dto.ProjectSnapshot;
import com.cloudflow.project.service.ProjectLookupService;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Builds the pull request's exact head commit into an image tagged with the PR number and commit,
 * starts it in isolation (its own Kubernetes namespace, or the separate preview Docker network),
 * waits until it is healthy and only then publishes its URL. The previous commit keeps serving
 * until the new one is ready.
 */
@Component
public class PreviewRunner {

  private static final Logger log = LoggerFactory.getLogger(PreviewRunner.class);
  private static final String GENERATED_DOCKERFILE = ".cloudflow.Dockerfile";

  private final ConcurrentHashMap<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();

  private final PreviewStateService state;
  private final ProjectLookupService projects;
  private final OrganizationLookupService organizations;
  private final DeploymentConfigService configs;
  private final VariableService variables;
  private final SourceFetcher sourceFetcher;
  private final DockerfileGenerator dockerfileGenerator;
  private final ContainerRuntime runtime;
  private final ObjectProvider<KubernetesPreviewRuntime> kubernetes;
  private final ImageScanner imageScanner;
  private final ScanProperties scanProperties;
  private final HealthChecker healthChecker;
  private final DeploymentEndpoints endpoints;
  private final DeploymentProperties deploymentProperties;
  private final PreviewProperties properties;
  private final EdgeProperties edge;

  public PreviewRunner(
      PreviewStateService state,
      ProjectLookupService projects,
      OrganizationLookupService organizations,
      DeploymentConfigService configs,
      VariableService variables,
      SourceFetcher sourceFetcher,
      DockerfileGenerator dockerfileGenerator,
      ContainerRuntime runtime,
      ObjectProvider<KubernetesPreviewRuntime> kubernetes,
      ImageScanner imageScanner,
      ScanProperties scanProperties,
      HealthChecker healthChecker,
      DeploymentEndpoints endpoints,
      DeploymentProperties deploymentProperties,
      PreviewProperties properties,
      EdgeProperties edge) {
    this.state = state;
    this.projects = projects;
    this.organizations = organizations;
    this.configs = configs;
    this.variables = variables;
    this.sourceFetcher = sourceFetcher;
    this.dockerfileGenerator = dockerfileGenerator;
    this.runtime = runtime;
    this.kubernetes = kubernetes;
    this.imageScanner = imageScanner;
    this.scanProperties = scanProperties;
    this.healthChecker = healthChecker;
    this.endpoints = endpoints;
    this.deploymentProperties = deploymentProperties;
    this.properties = properties;
    this.edge = edge;
  }

  /** The per-preview lock: builds and cleanups of one preview never overlap. */
  ReentrantLock lockFor(UUID previewId) {
    return locks.computeIfAbsent(previewId, id -> new ReentrantLock());
  }

  /**
   * Builds the queued commit. If a build is already running it returns at once: the running build
   * picks up the newer commit when it finishes.
   */
  public void run(UUID previewId) {
    ReentrantLock lock = lockFor(previewId);
    if (!lock.tryLock()) {
      return;
    }
    try {
      Optional<PreviewJob> job;
      while ((job = state.begin(previewId)).isPresent()) {
        build(job.get());
      }
    } finally {
      lock.unlock();
    }
  }

  /** Waits for a running build of the preview to stop (used before cleanup). */
  boolean awaitIdle(UUID previewId, long timeoutSeconds) throws InterruptedException {
    ReentrantLock lock = lockFor(previewId);
    if (lock.tryLock(timeoutSeconds, TimeUnit.SECONDS)) {
      lock.unlock();
      return true;
    }
    return false;
  }

  private void build(PreviewJob job) {
    PreviewLog logs = new PreviewLog();
    Path work =
        deploymentProperties
            .workDirectory()
            .resolve("preview-" + job.previewId() + "-" + System.nanoTime());
    String newWorkload = null;
    try {
      if (job.baseEnvironmentId() == null) {
        throw new PreviewFailure(
            "The project has no Development or Staging environment; previews reuse its build"
                + " settings");
      }
      ProjectSnapshot project = projects.snapshot(job.projectId());
      DeploymentSettings settings = configs.settings(job.baseEnvironmentId());
      DeploymentTarget target = effectiveTarget(job.target());

      logs.add("Fetching " + project.repositoryFullName() + " at " + shortSha(job.commitSha()));
      SourceCheckout source;
      try {
        Files.createDirectories(work);
        source = sourceFetcher.fetch(job.actingUserId(), project, job.commitSha(), work);
      } catch (IOException | RuntimeException e) {
        throw new PreviewFailure("Could not retrieve the pull request code: " + e.getMessage());
      }
      AppType appType = AppTypeDetector.detect(source.rootFileNames());
      logs.add("Detected " + appType);
      checkStillWanted(job);

      Path dockerfile = dockerfileFor(settings, appType, source, logs);
      String imageTag = imageTag(project, job);
      logs.add("Building image " + imageTag);
      runtime.build(source.directory(), dockerfile, imageTag, logs.sink());
      scan(imageTag, logs);
      if (deploymentProperties.pushImages() || target == DeploymentTarget.KUBERNETES) {
        logs.add("Pushing " + imageTag);
        runtime.push(imageTag, logs.sink());
      }
      checkStillWanted(job);

      state.deploying(job.previewId(), job.commitSha(), logs.text());
      String namespace =
          target == DeploymentTarget.KUBERNETES
              ? KubernetesPreviewRuntime.namespaceFor(job.pullRequestNumber(), project.slug())
              : null;
      ContainerSpec spec = spec(job, project, settings, target, imageTag);
      logs.add("Starting " + spec.name() + " on " + target.label());
      RunningContainer container =
          target == DeploymentTarget.KUBERNETES
              ? kubernetes
                  .getObject()
                  .deploy(
                      namespace,
                      job.previewId().toString(),
                      spec,
                      new KubernetesPreviewRuntime.Quota(
                          properties.quotaCpu(), properties.quotaMemory(), properties.quotaPods()))
              : runtime.run(spec);
      newWorkload = container.id();
      awaitHealthy(job, container, settings, target, logs);

      String directUrl =
          container.hostPort() == null
              ? null
              : "http://" + endpoints.publicHost(target) + ":" + container.hostPort();
      String previewUrl =
          edge.enabled()
              ? edge.url(
                  EdgeNames.previewHost(job.pullRequestNumber(), project.slug(), edge.domain()))
              : directUrl;
      logs.add("Preview is ready at " + previewUrl);
      Optional<String> retire =
          state.ready(
              job.previewId(),
              new PreviewStateService.ReadyWorkload(
                  job.commitSha(),
                  imageTag,
                  container.id(),
                  container.name(),
                  container.hostPort(),
                  settings.containerPort(),
                  namespace,
                  previewUrl,
                  directUrl),
              logs.text());
      newWorkload = null;
      retire.ifPresent(this::removeQuietly);
    } catch (PreviewSuperseded e) {
      logs.add("Stopped: " + e.getMessage());
      removeQuietly(newWorkload);
    } catch (PreviewFailure | ContainerRuntime.RuntimeFailure e) {
      logs.add("ERROR " + e.getMessage());
      removeQuietly(newWorkload);
      state.fail(job.previewId(), job.commitSha(), e.getMessage(), logs.text());
    } catch (RuntimeException e) {
      log.error("Preview {} failed unexpectedly", job.previewId(), e);
      logs.add("ERROR Unexpected error: " + e.getMessage());
      removeQuietly(newWorkload);
      state.fail(
          job.previewId(), job.commitSha(), "Unexpected error: " + e.getMessage(), logs.text());
    } finally {
      deleteRecursively(work);
    }
  }

  private DeploymentTarget effectiveTarget(DeploymentTarget requested) {
    return requested == DeploymentTarget.KUBERNETES && kubernetes.getIfAvailable() != null
        ? DeploymentTarget.KUBERNETES
        : DeploymentTarget.DOCKER;
  }

  private ContainerSpec spec(
      PreviewJob job,
      ProjectSnapshot project,
      DeploymentSettings settings,
      DeploymentTarget target,
      String imageTag) {
    Map<String, String> environment = new LinkedHashMap<>();
    environment.put("PORT", String.valueOf(settings.containerPort()));
    // Never secrets: a pull request runs untrusted code.
    environment.putAll(variables.resolveNonSecret(job.baseEnvironmentId()));
    environment.put("CLOUDFLOW_ENVIRONMENT", "preview");
    environment.put("CLOUDFLOW_PREVIEW_PR", String.valueOf(job.pullRequestNumber()));
    environment.put("CLOUDFLOW_DEPLOYMENT_ID", job.previewId().toString());
    environment.put("CLOUDFLOW_DATA_DIR", DockerfileGenerator.DATA_DIRECTORY);
    BigDecimal cpu =
        settings.cpuLimit() == null
            ? properties.cpuLimit()
            : settings.cpuLimit().min(properties.cpuLimit());
    int memory =
        settings.memoryLimitMb() == null
            ? properties.memoryLimitMb()
            : Math.min(settings.memoryLimitMb(), properties.memoryLimitMb());
    return new ContainerSpec(
        target,
        "cf-pr" + job.pullRequestNumber() + "-" + project.slug() + "-" + shortSha(job.commitSha()),
        imageTag,
        environment,
        settings.containerPort(),
        properties.network(),
        volumeName(job.previewId()),
        DockerfileGenerator.DATA_DIRECTORY,
        cpu,
        memory,
        Map.of(
            "cloudflow.managed", "true",
            "cloudflow.project", project.id().toString(),
            "cloudflow.preview", job.previewId().toString()));
  }

  static String volumeName(UUID previewId) {
    return "cf-preview-" + previewId;
  }

  private void awaitHealthy(
      PreviewJob job,
      RunningContainer container,
      DeploymentSettings settings,
      DeploymentTarget target,
      PreviewLog logs) {
    URI url =
        endpoints.probeUrl(
            target,
            container.name(),
            container.hostPort(),
            settings.containerPort(),
            settings.healthCheckPath());
    if (url == null) {
      throw new PreviewFailure("The preview's port is not reachable for health checks");
    }
    logs.add("Waiting for " + url + " to respond");
    Instant deadline = Instant.now().plus(deploymentProperties.healthCheckTimeout());
    HealthProbe probe;
    while (true) {
      ContainerState containerState = runtime.inspect(container.id());
      if (!containerState.exists() || !containerState.running()) {
        throw new PreviewFailure(
            "The preview stopped during startup"
                + (containerState.exitCode() == null
                    ? ""
                    : " (exit code " + containerState.exitCode() + ")"));
      }
      probe = healthChecker.probe(url);
      if (probe.healthy()) {
        logs.add("Healthy: HTTP " + probe.statusCode() + " in " + probe.responseTimeMs() + " ms");
        return;
      }
      if (Instant.now().isAfter(deadline)) {
        throw new PreviewFailure(
            "Health check did not pass within "
                + deploymentProperties.healthCheckTimeout().toSeconds()
                + "s (last result: "
                + (probe.statusCode() != null ? "HTTP " + probe.statusCode() : probe.error())
                + ")");
      }
      checkStillWanted(job);
      try {
        Thread.sleep(deploymentProperties.healthCheckInterval());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new PreviewFailure("Interrupted");
      }
    }
  }

  private void scan(String imageTag, PreviewLog logs) {
    if (!scanProperties.enabled()) {
      return;
    }
    logs.add("Scanning " + imageTag + " (Trivy)");
    Optional<ScanResult> result = imageScanner.scan(imageTag, logs.sink());
    if (result.isEmpty()) {
      logs.add("Continuing without vulnerability scan results");
      return;
    }
    ScanStatus status = ScanPolicy.evaluate(result.get(), scanProperties.blockOnCritical());
    logs.add(result.get().critical() + " critical, " + result.get().high() + " high");
    if (status == ScanStatus.BLOCKED) {
      throw new PreviewFailure("The image is blocked by the vulnerability policy");
    }
  }

  private Path dockerfileFor(
      DeploymentSettings settings, AppType appType, SourceCheckout source, PreviewLog logs) {
    if (settings.template() == ConfigTemplate.DOCKER) {
      Path dockerfile = source.directory().resolve(settings.dockerfilePath()).normalize();
      if (!dockerfile.startsWith(source.directory()) || !Files.isRegularFile(dockerfile)) {
        throw new PreviewFailure(
            "No Dockerfile found at '" + settings.dockerfilePath() + "' in the pull request");
      }
      return dockerfile;
    }
    Path dockerfile = source.directory().resolve(GENERATED_DOCKERFILE);
    try {
      Files.writeString(dockerfile, dockerfileGenerator.generate(settings, appType));
    } catch (IOException e) {
      throw new PreviewFailure("Could not write the generated Dockerfile: " + e.getMessage());
    }
    logs.add("Generated a Dockerfile from the " + settings.template().label() + " template");
    return dockerfile;
  }

  /** Immutable tag: project, PR number and commit (never only a mutable "latest"). */
  private String imageTag(ProjectSnapshot project, PreviewJob job) {
    return deploymentProperties.registry()
        + "/"
        + organizations.slug(project.organizationId())
        + "/"
        + project.slug()
        + ":pr-"
        + job.pullRequestNumber()
        + "-"
        + shortSha(job.commitSha());
  }

  private void checkStillWanted(PreviewJob job) {
    if (!state.stillWanted(job.previewId(), job.commitSha())) {
      throw new PreviewSuperseded();
    }
  }

  private void removeQuietly(String workloadId) {
    if (workloadId == null) {
      return;
    }
    try {
      runtime.remove(workloadId);
    } catch (RuntimeException e) {
      log.warn("Could not remove preview workload {}", workloadId, e);
    }
  }

  private static String shortSha(String sha) {
    return sha.substring(0, Math.min(7, sha.length()));
  }

  private static void deleteRecursively(Path directory) {
    if (!Files.exists(directory)) {
      return;
    }
    try (Stream<Path> paths = Files.walk(directory)) {
      for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(path);
      }
    } catch (IOException e) {
      log.warn("Could not delete {}", directory, e);
    }
  }

  static class PreviewFailure extends RuntimeException {
    PreviewFailure(String message) {
      super(message);
    }
  }

  static class PreviewSuperseded extends RuntimeException {
    PreviewSuperseded() {
      super("a newer commit or a cleanup replaced this build");
    }
  }
}
