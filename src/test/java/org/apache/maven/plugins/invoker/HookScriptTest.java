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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.maven.plugins.invoker.model.BuildJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the result and the output of the selector, pre-build and post-build scripts do. The scripts are in
 * <code>src/test/resources/projects</code> or in the test, a failed assertion in one of them fails the goal.
 */
class HookScriptTest {

    private static final String CLONE = "<cloneProjectsTo>${project.build.directory}/it</cloneProjectsTo>";

    private static final String SETUP_AND_VERIFY =
            CLONE + "<preBuildHookScript>setup</preBuildHookScript><postBuildHookScript>verify</postBuildHookScript>";

    @TempDir
    Path tempDir;

    private MojoRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        runner = new MojoRunner(tempDir);
    }

    private static String pom(String project) {
        return project + File.separator + "pom.xml";
    }

    @Test
    void jobVariableAgreesWithTheOtherVariables() throws Exception {
        runner.withProjects("script-job-variable");

        runner.execute("run", CLONE + "<postBuildHookScript>verify</postBuildHookScript>");

        assertThat(runner.path("target/it/groovy/job-checked.txt")).isRegularFile();
        assertThat(runner.path("target/it/beanshell/job-checked.txt")).isRegularFile();
    }

    @Test
    void interpreterIsDetectedFromTheFileExtension() throws Exception {
        runner.withProjects("script-interpreter-detection");

        runner.execute("run", CLONE);

        assertThat(runner.path("target/it/beanshell/target/prebuild.bsh")).isRegularFile();
        assertThat(runner.path("target/it/beanshell/target/postbuild.bsh")).isRegularFile();
        assertThat(runner.path("target/it/groovy/target/prebuild.groovy")).isRegularFile();
        assertThat(runner.path("target/it/groovy/target/postbuild.groovy")).isRegularFile();
    }

    @Test
    void errorsInScriptsDoNotEscapeTheJob() throws Exception {
        runner.withProjects("script-errors");

        runner.execute("run", SETUP_AND_VERIFY + "<ignoreFailures>true</ignoreFailures>");

        for (String project : new String[] {"beanshell", "groovy"}) {
            assertThat(runner.path("target/it/" + project + "/touch.txt")).exists();
            assertThat(runner.report(project).getResult()).isEqualTo(BuildJob.Result.FAILURE_PRE_HOOK);
        }
        assertThat(runner.getInvocations()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void outputOfFailedScriptsIsOnTheConsoleOnlyWithStreamLogs(boolean streamLogs) throws Exception {
        runner.withProjects("script-streamLogs");

        runner.execute(
                "run",
                CLONE + "<preBuildHookScript>setup</preBuildHookScript><ignoreFailures>true</ignoreFailures>"
                        + "<streamLogs>" + streamLogs + "</streamLogs>");

        String outOfMemory = "java.lang.OutOfMemoryError: Requested array size exceeds VM limit";
        String failedAssertion = "assert pom.contains(\"<modelVersion>9.9.9</modelVersion>\")";
        assertThat(runner.path("target/it/beanshell/touch.txt")).exists();
        assertThat(runner.path("target/it/groovy/touch.txt")).exists();
        assertThat(runner.read("target/it/beanshell/build.log")).contains("Output form beanshell script", outOfMemory);
        assertThat(runner.read("target/it/groovy/build.log"))
                .contains("Output from groovy script", "Assertion failed:", failedAssertion);

        String beanShell = "[INFO] [" + pom("beanshell") + "] ";
        String groovy = "[INFO] [" + pom("groovy") + "] ";
        String console = String.join("\n", runner.getConsole());
        assertThat(console)
                .contains(
                        beanShell + "org.apache.maven.shared.scriptinterpreter.ScriptEvaluationException: "
                                + outOfMemory,
                        beanShell + "FAILED",
                        "Assertion failed:",
                        failedAssertion,
                        groovy + "FAILED");
        if (streamLogs) {
            assertThat(console)
                    .contains(beanShell + "Output form beanshell script", groovy + "Output from groovy script");
        } else {
            assertThat(console).doesNotContain("Output form beanshell script", "Output from groovy script");
        }
    }

    @Test
    void userPropertiesThatAreNoStringsArePassedAsStrings() throws Exception {
        runner.withProject("project")
                .withFile(
                        "src/it/project/prebuild.groovy",
                        "def v = 'x'\ncontext.get('userProperties').put('gstring', \"val-${v}\")\ntrue\n");

        runner.execute("run", CLONE);

        assertThat(runner.getInvocations())
                .extracting(request -> request.getProperties().get("gstring"))
                .containsExactly("val-x");
    }

    @Test
    void selectorScriptDecidesWhetherTheProjectIsBuilt() throws Exception {
        runner.withProjects("selector-scripts");

        runner.execute("run", CLONE + "<ignoreFailures>true</ignoreFailures>");

        for (String project : new String[] {"script-ret-true", "script-ret-quiet"}) {
            assertThat(runner.path("target/it/" + project + "/target/touch.txt"))
                    .isRegularFile();
            assertThat(runner.report(project).getResult()).isEqualTo(BuildJob.Result.SUCCESS);
        }
        for (String project : new String[] {"script-ret-false", "script-ret-other", "script-throw"}) {
            assertThat(runner.path("target/it/" + project + "/target/touch.txt"))
                    .doesNotExist();
        }
        assertThat(runner.report("script-ret-false").getResult()).isEqualTo(BuildJob.Result.SKIPPED);
        assertThat(runner.report("script-ret-other").getResult()).isEqualTo(BuildJob.Result.SKIPPED);
        assertThat(runner.report("script-throw").getResult()).isEqualTo(BuildJob.Result.ERROR);
        assertThat(runner.getInvokedProjects()).containsExactlyInAnyOrder("script-ret-true", "script-ret-quiet");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void consoleLinesOfAJobCarryItsProject(int parallelThreads) throws Exception {
        for (String project : new String[] {"alpha", "beta"}) {
            runner.withProject(project)
                    .withFile(
                            "src/it/" + project + "/setup.groovy",
                            "println('Output from setup script for " + project + "')\n");
        }

        runner.execute(
                "run",
                CLONE + "<preBuildHookScript>setup</preBuildHookScript><streamLogs>true</streamLogs>"
                        + "<parallelThreads>" + parallelThreads + "</parallelThreads>");

        assertThat(runner.getInvokedProjects()).containsExactlyInAnyOrder("alpha", "beta");
        List<String> console = runner.getConsole();
        for (String project : new String[] {"alpha", "beta"}) {
            String prefix = "[" + pom(project) + "] ";
            assertThat(console).anyMatch(line -> line.contains(prefix + "starting"));
            assertThat(console).anyMatch(line -> line.contains(prefix + "SUCCESS ("));
            assertThat(console).anyMatch(line -> line.contains(prefix + "Running pre-build script"));
            assertThat(console).anyMatch(line -> line.contains(prefix + "Output from setup script for " + project));
            // the prefix is only for the console
            assertThat(new String(
                            Files.readAllBytes(runner.path("target/it/" + project + "/build.log")),
                            StandardCharsets.UTF_8))
                    .contains("Running pre-build script")
                    .doesNotContain(prefix.trim());
        }
        // the project is in a start line once, as the prefix
        List<String> starts = console.stream()
                .filter(line -> line.contains("] starting"))
                .map(line -> line.replaceFirst("\\[(alpha|beta).pom\\.xml]", ""))
                .collect(Collectors.toList());
        assertThat(starts).hasSize(2).noneMatch(line -> line.contains("pom.xml"));
    }
}
