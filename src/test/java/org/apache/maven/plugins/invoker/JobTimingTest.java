/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.plugins.invoker;

import java.io.File;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Properties;

import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.apache.maven.plugins.invoker.model.io.xpp3.BuildJobXpp3Reader;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Settings;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.apache.maven.shared.invoker.InvocationResult;
import org.apache.maven.shared.invoker.Invoker;
import org.apache.maven.shared.scriptinterpreter.ScriptRunner;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests the start time and the time per stage that a job records in its build report.
 */
class JobTimingTest {

    private static final float STAGE_SECONDS = 0.04F;

    @TempDir
    Path tempDir;

    private InvokerMojo mojo;

    private InvocationResult result;

    private Path projectDir;

    private File reportsDirectory;

    @BeforeEach
    void setUp() throws Exception {
        Invoker invoker = mock(Invoker.class);
        result = mock(InvocationResult.class);
        when(invoker.execute(any(InvocationRequest.class))).thenAnswer(invocation -> {
            Thread.sleep(50);
            return result;
        });

        MavenProject mavenProject = new MavenProject();
        mavenProject.setFile(tempDir.resolve("pom.xml").toFile());
        mojo = new InvokerMojo(invoker, null, null, new InterpolatorUtils(mavenProject));

        Path projects = Files.createDirectories(tempDir.resolve("src/it"));
        projectDir = Files.createDirectories(projects.resolve("job"));
        Files.write(projectDir.resolve("pom.xml"), "<project/>".getBytes(StandardCharsets.UTF_8));
        reportsDirectory = Files.createDirectories(tempDir.resolve("reports")).toFile();

        setVariableValueToObject(mojo, "projectsDirectory", projects.toFile());
        setVariableValueToObject(mojo, "reportsDirectory", reportsDirectory);
        setVariableValueToObject(mojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(mojo, "project", mavenProject);
        setVariableValueToObject(mojo, "settings", new Settings());
        setVariableValueToObject(mojo, "filteredPomPrefix", "");
        setVariableValueToObject(mojo, "noLog", true);
        setVariableValueToObject(mojo, "suppressSummaries", true);
        setVariableValueToObject(mojo, "preBuildHookScript", "prebuild");
        setVariableValueToObject(mojo, "postBuildHookScript", "postbuild");
        setVariableValueToObject(mojo, "scriptRunner", new ScriptRunner());
        setVariableValueToObject(mojo, "actualMavenVersion", "3.9.0");
        setVariableValueToObject(mojo, "writeJunitReport", true);
        setVariableValueToObject(mojo, "junitPackageName", "maven.invoker.it");
        mojo.setLog(mock(Log.class));

        Files.write(projectDir.resolve("prebuild.groovy"), "sleep(50)\n".getBytes(StandardCharsets.UTF_8));
        Files.write(projectDir.resolve("postbuild.groovy"), "sleep(50)\n".getBytes(StandardCharsets.UTF_8));
    }

    private void runJob(BuildJob job) throws Exception {
        mojo.runBuild(tempDir.resolve("src/it").toFile(), job, null, null, "21", new Properties());
    }

    @Test
    void jobRecordsStartTimeAndTimePerStage() throws Exception {
        Instant before = Instant.now().minusMillis(1);

        BuildJob job = new BuildJob("job/pom.xml");
        runJob(job);

        assertThat(job.getResult()).isEqualTo(BuildJob.Result.SUCCESS);
        assertThat(Instant.parse(job.getStartTime())).isBetween(before, Instant.now());
        assertThat(job.getPreBuildHookTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
        assertThat(job.getMavenTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
        assertThat(job.getPostBuildHookTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
        assertThat(job.getPreBuildHookTime() + job.getMavenTime() + job.getPostBuildHookTime())
                .isLessThanOrEqualTo(job.getTime() + 0.05F);
    }

    @Test
    void reportsCarryStartTimeAndTimePerStage() throws Exception {
        BuildJob job = new BuildJob("job/pom.xml");
        runJob(job);

        BuildJob written;
        try (InputStream in = Files.newInputStream(reportsDirectory.toPath().resolve("BUILD-job.xml"))) {
            written = new BuildJobXpp3Reader().read(in);
        }
        assertThat(written.getStartTime()).isEqualTo(job.getStartTime());
        assertThat(written.getPreBuildHookTime()).isEqualTo(job.getPreBuildHookTime());
        assertThat(written.getMavenTime()).isEqualTo(job.getMavenTime());
        assertThat(written.getPostBuildHookTime()).isEqualTo(job.getPostBuildHookTime());

        Xpp3Dom testsuite;
        try (Reader reader =
                Files.newBufferedReader(reportsDirectory.toPath().resolve("TEST-job.xml"), StandardCharsets.UTF_8)) {
            testsuite = Xpp3DomBuilder.build(reader);
        }
        assertThat(testsuite.getAttribute("timestamp")).isEqualTo(job.getStartTime());
        assertThat(testsuite.getChild("testcase").getAttribute("timestamp")).isEqualTo(job.getStartTime());
    }

    @Test
    void failedBuildRecordsTheTimeOfEveryStageThatRan() throws Exception {
        when(result.getExitCode()).thenReturn(1);

        BuildJob job = new BuildJob("job/pom.xml");
        runJob(job);

        assertThat(job.getResult()).isEqualTo(BuildJob.Result.FAILURE_BUILD);
        assertThat(job.getStartTime()).isNotNull();
        assertThat(job.getPreBuildHookTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
        assertThat(job.getMavenTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
        assertThat(job.getPostBuildHookTime()).isGreaterThanOrEqualTo(STAGE_SECONDS);
    }

    @Test
    void timesAreWrittenInPlainDecimalNotation() throws Exception {
        runJob(new BuildJob("job/pom.xml"));

        String report = new String(
                Files.readAllBytes(reportsDirectory.toPath().resolve("BUILD-job.xml")), StandardCharsets.UTF_8);
        assertThat(report).containsPattern("mavenTime=\"\\d+\\.\\d{1,3}\"").doesNotContainPattern("Time=\"[^\"]*E");
    }

    @Test
    void rerunDoesNotAddUpTheTimesOfThePreviousExecution() throws Exception {
        BuildJob job = new BuildJob("job/pom.xml");
        runJob(job);
        job.setPreBuildHookTime(100);
        job.setMavenTime(100);
        job.setPostBuildHookTime(100);

        runJob(job);

        assertThat(job.getPreBuildHookTime()).isLessThan(100);
        assertThat(job.getMavenTime()).isLessThan(100);
        assertThat(job.getPostBuildHookTime()).isLessThan(100);
    }

    @Test
    void skippedRerunDoesNotReportTimeOfPreviousExecution() throws Exception {
        BuildJob job = new BuildJob("job/pom.xml");
        runJob(job);
        assertThat(job.getTime()).isGreaterThan(0);

        Properties skipJre = new Properties();
        skipJre.setProperty("invoker.java.version", "1.8");
        mojo.runBuild(tempDir.resolve("src/it").toFile(), job, null, null, "21", skipJre);

        assertThat(job.getResult()).isEqualTo(BuildJob.Result.SKIPPED);
        assertThat(job.getStartTime()).isNull();
        assertThat(job.getTime()).isZero();
    }
}
