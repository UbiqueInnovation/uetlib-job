# CHANGELOG

## 6.3.0

- `BaseInputJob` no longer keeps its input files in memory.

### Breaking Changes

- `BaseInputJob.loadInputs()` returns `DataAndFileProvider` instead of the deprecated `DataAndInput`:
    - `new DataAndInput<>(data)` -> `DataAndFileProvider.of(data)`
    - `new DataAndInput<>(data, ByteFile.fromBytes(bytes, name, contentType))` ->
      `DataAndFileProvider.of(data, name, FileProvider.of(bytes))`
- `JobRunInputDeclaration.from(JobRun, ByteFile)` replaced by `from(JobRun, String, FileProvider)`.
- Remove unused `JobRunInputEntity.from(JobRun, ByteFile)`.

## 6.2.4

- Ignore unknown properties / property values instead of throwing.

## 6.2.3

- Fix Queue reconciliation failed with `ObjectOptimisticLockingFailureException`
- Fix `REPLACE_RUN` could delete a just-claimed queued run
- Fix `DISCARD_NEW` and `DISCARD_IF_RUNNING` at new version deployments not waiting anymore.
- Add default `QUEUE_BEHAVIOR` `ALLOW_DISTINCT`, replacing default `REPLACE_RUN`.

## 6.2.2

- Fixed-rate triggers fixed across lease moves (new rollouts, node drain).

## 6.2.1

- Final removal of last leftover `job-primary-triggers` mentions.

## 6.2.0

- Remove `job-primary-triggers` profile in favor of `job-no-primary`. If upgrading from `<6.0.0`, ignore this and the
  respective breaking change.
- Extract `ApplicationReady`-Event Listener into an own class to fix Triggers on startup
- Improved nullability annotations for job properties
- `JobSubmissionService` now looks up job ids lazily instead of snapshotting them at startup, so jobs registered after
  the service was created (startup order, rolling deployments) can be submitted.

### Feature: Allow run immediately

- Add `allow-parallel-run` endpoint + functionality to force a queued run to start immediately
- Fix parallel runs check only checked if the latest run of this job finished, not any run
- A dedicated `--job --run <id>` executes the run without checking the parallel run condition

### Breaking Changes

- Apply Migration `update_uetlib_6_2_0.sql` to add column `t_job_run_queue.allow_parallel_run`.

## 6.1.2

- Configure the maximum concurrent job run input directory deletions per application instance with
  `ch.uetlib.job.cleanup.run-input-concurrency` (default 32). Was previously unbounded.

## 6.1.1

- Allow setting CPU limit for Kubernetes jobs using `JobPropertyDefinitions.K8S_LIMITS_CPU`

## 6.1.0

- `uetlib-parent` updated to
  `2026.11.5`: [Changelog/2026.11.5](https://github.com/UbiqueInnovation/uetlib-parent/blob/main/CHANGELOG.md#2026115) [Diff/2026.11.1-2026.11.5](https://github.com/UbiqueInnovation/uetlib-parent/compare/v2026.11.1...v2026.11.5)
- `uetlib-core` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-core/blob/main/CHANGELOG.md#310) [Diff/3.0.1-3.1.0](https://github.com/UbiqueInnovation/uetlib-core/compare/v3.0.1...v3.1.0)
- `uetlib-db` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-db/blob/main/CHANGELOG.md#310) [Diff/3.0.1-3.1.0](https://github.com/UbiqueInnovation/uetlib-db/compare/v3.0.1...v3.1.0)
- `uetlib-inotify-java` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-inotify-java/blob/main/CHANGELOG.md#310) [Diff/3.0.3-3.1.0](https://github.com/UbiqueInnovation/uetlib-inotify-java/compare/v3.0.3...v3.1.0)
- `uetlib-monitoring` updated to
  `3.2.0`: [Changelog/3.2.0](https://github.com/UbiqueInnovation/uetlib-monitoring/blob/main/CHANGELOG.md#320) [Diff/3.0.2-3.2.0](https://github.com/UbiqueInnovation/uetlib-monitoring/compare/v3.0.2...v3.2.0)
- `uetlib-spring-boot` updated to
  `4.1.0`: [Changelog/4.1.0](https://github.com/UbiqueInnovation/uetlib-spring-boot/blob/main/CHANGELOG.md#410) [Diff/4.0.2-4.1.0](https://github.com/UbiqueInnovation/uetlib-spring-boot/compare/v4.0.2...v4.1.0)
- `uetlib-storage-spring-boot` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-storage-spring-boot/blob/main/CHANGELOG.md#310) [Diff/3.0.2-3.1.0](https://github.com/UbiqueInnovation/uetlib-storage-spring-boot/compare/v3.0.2...v3.1.0)
- `uetlib-test` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-test/blob/main/CHANGELOG.md#310) [Diff/3.0.1-3.1.0](https://github.com/UbiqueInnovation/uetlib-test/compare/v3.0.1...v3.1.0)
- `uetlib-testcontainers` updated to
  `3.1.0`: [Changelog/3.1.0](https://github.com/UbiqueInnovation/uetlib-testcontainers/blob/main/CHANGELOG.md#310) [Diff/3.0.1-3.1.0](https://github.com/UbiqueInnovation/uetlib-testcontainers/compare/v3.0.1...v3.1.0)
- Updated dependencies and actions.

- Validate registered job types before casting instead of catching and discarding `ClassCastException`.

- Build pull requests, including forks, and pushes to `main` instead of every branch push; use shared Maven
  workflows at `v1.1.1`.
- Fix the warnings of Error Prone's default checks: enum properties whose constants have bodies resolve their
  enum class with `getDeclaringClass()`, `JobApplicationExitStatus` declares its exit codes explicitly (values
  unchanged), case conversion uses `Locale.ROOT`, and Javadoc fixes.

## 6.0.7

### Fixes

- Provide the default `JobQueueDataSourceProvider` and `PgListenJobTriggerDataSourceProvider` from the
  autoconfiguration `ch.uetlib.job.autoconfigure.UetlibJobDataSourceProviderAutoConfiguration`.
- All bulk queue and daemon queries now flush before they clear.

## 6.0.6

- Use shared Maven workflows at `v1.1.0`: wait for the SonarCloud quality gate and analyse with the
  uetlib-only Sonar token.

## 6.0.5

- Use shared Maven build and publish workflows at `v1.0.0` to enforce formatting checks in CI.

## 6.0.4

- Update `uetlib-inotify-java` to `3.0.3` and close the inotify instance via `AutoCloseable`.

## 6.0.3

### Changes

- Dispatch jobs through `t_job_run_queue`; triggers enqueue runs instead of executing them directly. See
  [SCHEDULING.md](SCHEDULING.md).
- Register instances in `t_job_daemon`. A primary lease ensures one eligible instance enqueues trigger-driven runs.
- Add `GET /v1/status/instances` and identify the serving instance with the `X-Job-Instance` response header.
- Add the `QUEUE` property group: `QUEUE_BEHAVIOR`, `PRIORITY`, `JOB_RUN_TAINTS`, `CLAIM_TIMEOUT`, `QUEUE_TIMEOUT`
  and `CANCELLED_QUEUE_RETENTION`.
- Add `KubernetesJob.inheritCurrentPodLabels()` (default `false`). When enabled, dedicated job pods inherit labels
  from the spawning pod, excluding `app` and pod-specific labels. Explicit `K8S_POD_LABELS` take precedence.
- Add Apache-2.0 licensing for original code, third-party attribution, public Maven metadata and contribution/security
  guidance. Align parent, BOM and library references with the public migration releases.

### Fixes

- Update changed fixed trigger definitions without deleting and reinserting every trigger for the job.
- Deprecate `ch.ubique.backend.job.interface.secret` in favor of `ch.uetlib.job.interface.secret`, retaining the legacy
  property as a fallback rather than using its name as a literal secret.
- Correct job API Javadoc and formatting.

### Breaking changes

- Move Maven coordinates from `ch.ubique:uetlib-*` to `ch.uetlib:uetlib-*`.
- Move Java packages and class references from `ch.ubique.backend` and `ch.ubique.uetlib` to `ch.uetlib`.
- Rename supported configuration keys and references to `ch.uetlib.*`, including Spring bindings, `@Value`, conditions,
  scheduling and configuration files. External deployment configuration must be migrated too.
- Remove the inherited private artifact repository and deployment destination; private consumers must configure their
  own
  registry. Remove legacy backend database migration templates and their obsolete license notice.
- Add database tables `t_job_run_queue` and `t_job_daemon`.
- Remove `Job.priority()`, `Job.allowParallelRuns()` and `Job.forceRunOverridesAllowParallelRuns()`; use job properties
  `PRIORITY`, `ALLOW_PARALLEL_RUNS` and `FORCE_RUN_OVERRIDES_ALLOW_PARALLEL_RUNS` instead.
- Change default `PRIORITY` from `0` to `1`, allowing jobs to be deprioritized.
- Change `Job.supportsForceRun()` to default to `false`; `BaseStateJob` and `BaseInputJob` retain their overrides.
- Remove all `JobExecutorService.submit(Class, ...)` overloads; enqueue jobs with `JobService.queueNewRun(...)`.
- Remove `throws ClassNotFoundException` from public APIs such as `JobManualTriggerService`. Callers catching it may
  need updating.
- **(Outdated since `6.2.0`)** Run trigger coordination and status endpoints only with the `job-primary-triggers`
  profile.
- Replace `PgListenDataSourceProvider` with `PgListenJobTriggerDataSourceProvider` for job `PG_LISTEN` triggers and
  `JobQueueDataSourceProvider` for queue notifications.
- Change `POST /job/{id}/start` to report queue submission rather than execution. Its response changes from
  `JobSubmissionResult` to `QueueSubmissionResult`; failures return HTTP 400 with `{ "reason": "..." }`.

### Migration

- Apply `update_uetlib_6_0_0.sql` to create the queue and daemon tables.
- **(Outdated since `6.2.0`)** Add `job-primary-triggers` to the profiles of instances eligible to coordinate triggers.
- Applications with multiple datasources must supply the appropriate `JobQueueDataSourceProvider` and/or
  `PgListenJobTriggerDataSourceProvider` beans. Single-datasource applications need no additional beans.
- Run the public OpenRewrite migration, review its changes, then build and test the application:

```sh
mvn -U org.openrewrite.maven:rewrite-maven-plugin:6.46.1:run \
  -Drewrite.recipeArtifactCoordinates=ch.uetlib:uetlib-rewrite:RELEASE \
  -Drewrite.activeRecipes=ch.uetlib.MigrateToPublicUetlib
```

The recipe updates Maven coordinates and versions, Java references and known class-name resources. Review
application-owned packages, Kotlin, reflection patterns, native-access flags and persisted class names separately.
Use `:dryRun` instead of `:run` to preview the patch.

## 5.2.2

- Fix some `FutureReturnValueIgnored` warnings and catch some possible bugs while at it

## 5.2.1

- Fix exception in `JobControllerService#getJobProperties` when a job has duplicate property keys. This was undefined
  behavior but leads to runtime crashes when jobs are not configured correctly, so logs at `warn` level.

## 5.2.0

- `BaseStateJob`: Added support for customizing the behavior when the latest state could not be computed.

## 5.1.1

- Fix a non-null usage
- uetlib versions updated
- Keep file watchers running after job submission failures, such as temporary database outages,
  so later files are processed without restarting the application.

## Fixes

- `@Valid` on container elements, not wrappers
- Application Args support additional data
- Fix documentation: `@EnableJobs` does not include `ch.ubique.backend` by default
- Fix `@NotBlank` not valid on container

## 5.0.7

- latest uetlib parent
- version updates

## 5.0.6

### Fixes

- Fix `RunnerGroup` deserialization without `allowedJobs`
- Fix flaky `JobDBAppenderTest.testAppendPutsToQueue` by avoiding async background scheduler execution during tests

## 5.0.5

### Fixes

- Fix `SerializableMatchResult.fromMatcher` crashing with `StringIndexOutOfBoundsException` when the regex contains
  non-participating capturing groups (e.g. optional groups or unmatched alternation branches)
- Fix `SerializableMatchResult.group(int)` to use precomputed group values instead of recomputing via
  `text.substring()`, which also broke with lookbehind captures
- Remove unused `text` field from `SerializableMatchResult`

## 5.0.4

- uetlib versions updated
- updated actions to not run tests twice for sonar

## 5.0.3

- Fix `k8sJobName` nullability and NPE

## 5.0.2

- Fix `JobApplication` startup

## 5.0.1

### Breaking Changes

- `BaseStateJob#runnerForProcessing` takes `T latestState` as parameter instead of none
- null-marked

## 4.3.0

- null-marked
- update uetlib and github actions version

## 4.2.1

- `@Valid` on containers is deprecated

## 4.2.0

- When submission fails for a `BaseStateJob`, the new state is now set to `SCHEDULING_FAILED` instead of `SCHEDULED` to
  avoid starving the other Jobs in the runner group. `SCHEDULING_FAILED` is a newly introduces `JobRunState`.

## 4.1.2

### Improvements

- `JobSubmissionService` now only uses minimal bean dependencies.

## 4.1.1

### Improvements

- Latest uetlib versions

## Improvements

- `PgListenTriggerService` now requires a Bean `PgListenDataSourceProvider`, e.g.,
  `() -> dataSourceProperties`. A default that exposes the only available `DataSourceProperties`
  bean is provided if the user does not specify one.

## 4.0.6

### Fixes

- Fixed compatibility issue with newest `uetlib-job` version
- Improved timeout handling for `PgListenListener`

## 4.0.5

### Fixes

- `PG_LISTEN` triggers are now resilient to silently dropped (half-open) `LISTEN` connections: the connection enables
  TCP keepalive and a bounded socket timeout, and a periodic keepalive query forces a round-trip so a dead connection
  surfaces as an error and the listener reconnects instead of going permanently deaf. Added a `StatusCheck`
  (`PgListenListenerCheck`) that reports via the monitoring endpoint when a channel is no longer being actively
  monitored.

## 4.0.4

### Fixes

- Avoid retries for log DB insertion on non-transient errors, avoid spamming sentry indefinitely

## 4.0.3

### Fixes

- Filter illegal null character `0x00` in log messages before inserting them into the database.

## 4.0.2

### Fixes

- Fixed logging recursion in JobDBAppender

## 4.0.1

### Improvements

- Bulk insert of job run inputs, instead of one by one.

## 4.0.0

### Breaking Changes

- Altered `t_job_run` table to include `latest_state` for better performance and easier querying.

  When migrating, please apply `update_uetlib_4_0_0.sql`.

## 3.3.1

### Improvements

- Kubernetes support can be locallly disabled by setting the profile `disable-k8s`
- JDBC template used by this module was renamed to `jobJdbcTemplate` to make it easier for projects to configure this
  specific JDBC template

### Fixes

- JobService initialized `runnerGroups` to early.

## 3.3.0

- Major Performance improvements

## 3.2.2

- Made new `JobDBAppender` more robust.

## 3.2.1

- Improved performance of `JobDBAppender` by inserting log entries in batches.

## 3.2.0

- Drop `uetlib-spring-boot-validation` dependency in favor of `uetlib-spring-boot@v2.1.0`

## 3.1.0

### New Features

- Pulled `PgListenTrigger` from `2.2.0` into `3.x` release.

## 3.0.0

### Improvements

- Spring Boot 4 compatibility
- Add `CLEANUP_DAYS_TO_KEEP_SKIPPED` to clean skipped runs faster

### Breaking Changes

- Require all usages of `JobRunArguments.additionalData()` to implement the new interface
  `JobRunAdditionalData`

## 2.2.0

### New Features

- Added `PgListenTrigger` when running on PostgreSQL.

## 2.1.2

### Improvement

- Disabled Jobs are ignored for the `JobLastRunMaxAgeCheck`

## 2.1.1

### Fixes

- Job triggers can be updated again, not just added or removed

## 2.1.0

### Improvements

- Add response validation to `UetlibJobStatusController`. Configurable via
  ```properties
  ch.ubique.backend.spring.validation.response.fail.action=throw
  ch.ubique.backend.spring.validation.response.fail.log-level=error
  ```
  Defaults to `log` and `warn`, respectively.

## 2.0.1

### Fixes

- fix version of `io:kubernetes:client-java:24.0.0`

## 2.0.0

Retreat 2025 Edition

### New Features

- Added an option to kill jobs automatically after they exceeded their run-time or schedule-time limit. The behavior can
  be controlled using the job properties.
- Job Info endpoint now includes runner groups.
- Job runs persist the version tag of the image that was used to run the job.
- Added new `ACKNOWLEDGED` state and endpoint to acknowledge for job runs.
- Added new `CANCELLED` state to differentiate between a run that was willfully canceled from a run that could not
  complete (i.e. `UNFINISHED`).
- Added `RetryTrigger` to enable retrying failed job runs with a constant backoff.
- `JobStateCheck` can use new `StateCheckStrategy` for monitoring checks. The strategies can be set as JobProperty for
  each Job.
- Added option to disable jobs. A disabled job will never be triggered and cannot be started unless enabled again.

### Database migrations

- You will need to add the database migration `update_uetlib_2_0_0.sql` to your project.

### Breaking Changes

- Removed `Job.version` in favor of version tag.

## 1.4.6

### Fixes

- Job triggers can be updated again, not just added or removed

## 1.4.4

- Downgraded some log messages to debug

## Changes

- `JobRunStorage`: use built-in gzip handling instead of explicit gzip

## 1.4.2

### New Features

- Added `JobRunInputManager.save(Map)` method, to save multiple job run inputs at once.

## 1.4.1

### New Features

- It is now possible to download a zip archive containing all files from a Job Run.

## 1.4.0

### New Features

- The job module can now watch state changes and logs of Kubernetes jobs. This is particularly useful for running
  arbitrary images as jobs.

### Improvements

- If a dedicated Kubernetes job fails, a non 0 exit code is used.

## 1.3.5

### Fixes

- Added `-job` suffix to dedicated k8s-job `app`-label to avoid selectors for the main app to also affect the job pods.

## 1.3.4

### Improvements

- More concise logging

## 1.3.3

### Fixes

- Fixed log security over websockets

## 1.3.2

### Improvements

- Check level of all job checks can be configured using spring properties.

## 1.3.0

### Improvements

- Latest uetlib dependencies with Spring Boot 3.5 support

## 1.2.3

### Breaking Changes

- Status logs are now served from base path `/v1/status` to be protected under the security config.
    - `/v1/status/**` specific `SecurityFilterChain` and `JwtDecoder` moved to Uetlib. This requires implementing
      projects to remove the `JwtDecoder` and `securityMatcher("/v1/status/**")` from their security config, e.g.:
      ```diff
      - http.securityMatcher("/v1/status/**")
      -       .authorizeHttpRequests(
      -             authorize ->
      -                   authorize
      -                         .requestMatchers(HttpMethod.OPTIONS, statusEndpointPattern)
      -                         .permitAll()
      -                         .requestMatchers("/v1/status/**")
      -                         .authenticated())
      -       .oauth2ResourceServer(customizer -> customizer.jwt(withDefaults()));
      ```
      ```diff
      - @Bean
      - public JwtDecoder jwtDecoder(
      -         @Value("${ch.ubique.backend.job.interface.secret}") final String secret) {
      -     return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(), "HmacSHA256"))
      -             .macAlgorithm(MacAlgorithm.HS256)
      -             .build();
      - }
      ```
    - Additionally, you have to add a separate filter chain for the actuator endpoints. The following three filter
      chains suffice for the minimal job module security config with no additional exposed endpoints:
      ```
      /** Probably keep this one as-is to have the swagger documentation adequately protected */
      @Bean
      public SecurityFilterChain swaggerFilterChain(final HttpSecurity http) throws Exception {
          http.securityMatcher("/api-docs/**", "/api-docs*")
                  .authorizeHttpRequests(
                          customizer ->
                                  customizer
                                          .requestMatchers("/api-docs/**", "/api-docs*")
                                          .hasRole(SWAGGER))
                  .httpBasic(withDefaults());

          return http.build();
      }

      /**
       * Probably keep this one as-is to have only the necessary actuator endpoints exposed. The
       * management server usually runs on a separate port anyway, but still ;)
       */
      @Bean
      public SecurityFilterChain actuatorFilterChain(final HttpSecurity http) throws Exception {
          // EndpointRequest.toAnyEndpoint() matches all /actuator endpoints
          http.securityMatcher(EndpointRequest.toAnyEndpoint())
                  .authorizeHttpRequests(
                          customizer ->
                                  customizer
                                          .requestMatchers(
                                                  HttpMethod.GET,
                                                  "/actuator/health",
                                                  "/actuator/health/**",
                                                  "/actuator/prometheus")
                                          .permitAll());

          return http.build();
      }

      @Bean
      public SecurityFilterChain fallbackFilterChain(final HttpSecurity http) throws Exception {
          http.csrf(AbstractHttpConfigurer::disable);

          http.authorizeHttpRequests(
                  customizer ->
                          customizer
                                  .requestMatchers(HttpMethod.OPTIONS)
                                  .permitAll()
                                  .requestMatchers(HttpMethod.GET, "/v1/info", "/check")
                                  .permitAll()
                                  .anyRequest() // deny all others
                                  .denyAll());

          return http.build();
      }
      ```   

## 1.1.8

### Improvements

- Improved jobs not being set to `UNFINISHED` if they still produced logs recently.

## 1.1.7

### Improvements

- Jobs that produced log outputs within the last minute are never set to unfinished. This should improve the ability to
  run multiple replicas.

## 1.1.6

### Improvements

- `JobDBAppender` for exceptions does no longer throw an error for lines `>254` chars.

## 1.1.5

### Improvements

- Improved performance of reading log, by reducing number of DB queries from `n` to `1`, where `n`
  is the number of log lines.

## 1.1.4

### New Features

- File Triggers are now watched by Inotify if available.

## 1.1.3

### New Features

- Status Controller supports filtering by multiple states
- Added log endpoint to the status controller
- Added `LogService` to make logs more accessible to projects
- `JobExecutorService` returns a result

### Bugfix

- `TriggerCoordinatorService.onStartup` was called too early

## 1.1.2

- Updated `uetlib-parent` and `uetlib-storage-spring-boot` dependencies
- `JobRunArguments.additionalData` serialization and deserialization with the original object type
- Added `ReplayContext` to `JobRunArguments`

## 1.1.1

- Updated `uetlib-storage-spring-boot` dependency
- Removed `@PastOrPresent` validation from `JobRunEntity`

## 1.1.0

### New Features

- Support for job-run files. Any job-run files can be downloaded in the status interface now.
    - To use this feature, you can use the `JobRunInputManager` Bean.
    - Implement `JobRunInputProvider` in your Job if you want to customize the loading of input files.
- Disable triggers by activating the `job-disable-triggers` profile.

### Fixes

- Properly shutdown executor service in `FileTriggerService`
- Renamed DB migrations

## 1.0.0

First release. The code was moved
from [UbiqueInnovation/backend-jvm-lib](https://github.com/UbiqueInnovation/backend-jvm-lib).

