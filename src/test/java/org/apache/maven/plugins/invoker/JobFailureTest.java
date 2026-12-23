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
import java.nio.file.Path;

import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Which goal fails when a job fails, and what happens to the other jobs.
 */
class JobFailureTest {

    private static final String CLONE = "<cloneProjectsTo>${project.build.directory}/it</cloneProjectsTo>";

    private static final String SETUP_FAILS =
            CLONE + "<writeJunitReport>true</writeJunitReport><setupIncludes><setupInclude>project1</setupInclude>"
                    + "</setupIncludes>";

    private static final String TOUCH = "new File(basedir, 'touch.txt').createNewFile()\n";

    /** Fails when it runs for the first time in a project. */
    private static final String FAIL_ONCE =
            "def file = new File(basedir, 'touch.txt')\nif (!file.exists()) {\n    file.text = 'touch'\n"
                    + "    return false\n}\ntrue\n";

    @TempDir
    Path tempDir;

    private MojoRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        runner = new MojoRunner(tempDir);
    }

    private long consoleCount(String text) {
        return runner.getConsole().stream().filter(line -> line.contains(text)).count();
    }

    @Test
    void failedBuildFailsRun() throws Exception {
        runner.withProject("project").withForkedMaven(request -> 1);

        assertThatThrownBy(() -> runner.execute("run", CLONE))
                .isInstanceOf(MojoFailureException.class)
                .hasMessageStartingWith("1 build failed.");

        assertThat(runner.report("project").getResult()).isEqualTo(BuildJob.Result.FAILURE_BUILD);
    }

    @Test
    void failedBuildFailsVerifyAndNotIntegrationTest() throws Exception {
        runner.withProject("project").withForkedMaven(request -> 1);

        assertThatCode(() -> runner.execute("integration-test", CLONE)).doesNotThrowAnyException();
        assertThat(runner.getInvokedProjects()).containsExactly("project");

        assertThatThrownBy(() -> runner.execute("verify", ""))
                .isInstanceOf(MojoFailureException.class)
                .hasMessageStartingWith("1 build failed.");
    }

    @Test
    void failedPreBuildHookFailsRun() throws Exception {
        runner.withProject("project").withFile("src/it/project/prebuild.groovy", TOUCH + "return false\n");

        assertThatThrownBy(() -> runner.execute("run", CLONE)).isInstanceOf(MojoFailureException.class);

        assertThat(runner.path("target/it/project/touch.txt")).exists();
        assertThat(runner.report("project").getResult()).isEqualTo(BuildJob.Result.FAILURE_PRE_HOOK);
        assertThat(runner.getInvocations()).isEmpty();
    }

    @Test
    void failedPostBuildHookFailsRun() throws Exception {
        runner.withProject("project")
                .withFile("src/it/project/prebuild.groovy", TOUCH)
                .withFile("src/it/project/postbuild.groovy", "return false\n");

        assertThatThrownBy(() -> runner.execute("run", CLONE)).isInstanceOf(MojoFailureException.class);

        assertThat(runner.path("target/it/project/touch.txt")).exists();
        assertThat(runner.report("project").getResult()).isEqualTo(BuildJob.Result.FAILURE_POST_HOOK);
    }

    @Test
    void postBuildHookRunsAfterAFailedBuild() throws Exception {
        runner.withProject("project")
                .withFile("src/it/project/postbuild.groovy", TOUCH)
                .withForkedMaven(request -> 1);

        assertThatThrownBy(() -> runner.execute("run", CLONE)).isInstanceOf(MojoFailureException.class);

        assertThat(runner.path("target/it/project/touch.txt")).exists();
        assertThat(runner.report("project").getResult()).isEqualTo(BuildJob.Result.FAILURE_BUILD);
    }

    @Test
    void jobThatEndsWithAnErrorFailsVerify() throws Exception {
        runner.withProject("project")
                .withFile("src/it/project/invoker.properties", "invoker.timeoutInSeconds = soon\n");

        runner.execute("integration-test", CLONE);

        assertThat(runner.report("project").getResult()).isEqualTo(BuildJob.Result.ERROR);
        assertThat(runner.report("project").getFailureMessage()).isNotEmpty();

        assertThatThrownBy(() -> runner.execute("verify", ""))
                .isInstanceOf(MojoFailureException.class)
                .hasMessageStartingWith("1 build in error.");
        assertThat(consoleCount("Errors: 1")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"run", "verify"})
    void missingProjectsFailTheGoal(String goal) {
        assertThatThrownBy(() -> runner.execute(goal, "<failIfNoProjects>true</failIfNoProjects>"))
                .isInstanceOf(MojoFailureException.class)
                .hasMessage("No projects to invoke!");
    }

    @Test
    void missingProjectsDoNotFailIntegrationTest() throws Exception {
        // the parameter belongs to run and verify, a configuration for all goals sets it for integration-test, too
        runner.withUserProperty("invoker.failIfNoProjects", "true");

        runner.execute("integration-test", CLONE);

        assertThat(runner.getConsole()).contains("[INFO] No projects were selected for execution.");
        assertThatThrownBy(() -> runner.execute("verify", "")).isInstanceOf(MojoFailureException.class);
    }

    @Test
    void failedSetupJobSkipsTheOtherJobsOfRun() throws Exception {
        runner.withProject("project1").withProject("project2").withForkedMaven(request -> 1);

        assertThatThrownBy(() -> runner.execute("run", SETUP_FAILS)).isInstanceOf(MojoFailureException.class);

        assertSetupFailedAndOtherJobSkipped();
    }

    @Test
    void failedSetupJobSkipsTheOtherJobsOfIntegrationTestAndVerify() throws Exception {
        runner.withProject("project1").withProject("project2").withForkedMaven(request -> 1);

        runner.execute("integration-test", SETUP_FAILS);
        assertThatThrownBy(() -> runner.execute("verify", "")).isInstanceOf(MojoFailureException.class);

        assertSetupFailedAndOtherJobSkipped();
    }

    private void assertSetupFailedAndOtherJobSkipped() throws Exception {
        assertThat(runner.getInvokedProjects()).containsExactly("project1");

        BuildJob setup = runner.report("project1");
        assertThat(setup.getResult()).isEqualTo(BuildJob.Result.FAILURE_BUILD);
        assertThat(setup.getType()).isEqualTo(BuildJob.Type.SETUP);

        String reason = "Skipped due to setup job(s) failure";
        BuildJob skipped = runner.report("project2");
        assertThat(skipped.getResult()).isEqualTo(BuildJob.Result.SKIPPED);
        assertThat(skipped.getFailureMessage()).isEqualTo(reason);
        assertThat(runner.junitReport("project2").getAttribute("skipped")).isEqualTo("1");
        assertThat(runner.junitReport("project2")
                        .getChild("testcase")
                        .getChild("skipped")
                        .getValue())
                .isEqualTo(reason);

        assertThat(runner.getConsole()).contains("[INFO]   Passed: 0, Failed: 1, Errors: 0, Skipped: 1");
    }

    @Test
    void failedJobsAreRerun() throws Exception {
        runner.withProject("setup")
                .withFile("src/it/setup/postbuild.groovy", FAIL_ONCE)
                .withProject("project")
                .withFile("src/it/project/postbuild.groovy", FAIL_ONCE)
                .withForkedMaven(request -> {
                    request.getOutputHandler(null).consumeLine("[INFO] BUILD SUCCESS");
                    return 0;
                });

        runner.execute("run", CLONE + "<rerunFailingTestsCount>1</rerunFailingTestsCount>");

        assertThat(runner.getInvokedProjects()).containsExactly("setup", "setup", "project", "project");
        for (String project : new String[] {"setup", "project"}) {
            String prefix = "[" + project + File.separator + "pom.xml] ";
            assertThat(consoleCount(prefix + "FAILED")).isEqualTo(1);
            assertThat(consoleCount(prefix + "SUCCESS")).isEqualTo(1);
            // each execution has its own log
            assertThat(runner.read("target/it/" + project + "/build.log.1")).containsOnlyOnce("[INFO] BUILD SUCCESS");
            assertThat(runner.read("target/it/" + project + "/build.log")).containsOnlyOnce("[INFO] BUILD SUCCESS");
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void failedJobIsNotRerunWhenItIsSelectedOnTheCommandLine(boolean commandLine) throws Exception {
        // the project is selected in the configuration in both cases, only the user property turns rerunning off
        String configuration =
                CLONE + "<rerunFailingTestsCount>1</rerunFailingTestsCount><invokerTest>project</invokerTest>";
        runner.withProject("project").withFile("src/it/project/postbuild.groovy", FAIL_ONCE);

        if (commandLine) {
            runner.withUserProperty("invoker.test", "project");
            assertThatThrownBy(() -> runner.execute("run", configuration)).isInstanceOf(MojoFailureException.class);
        } else {
            runner.execute("run", configuration);
        }

        assertThat(consoleCount("Rerunning of failed jobs is disabled when the invoker.test user property is used"))
                .isEqualTo(commandLine ? 1 : 0);
        assertThat(consoleCount("] FAILED")).isEqualTo(1);
        assertThat(consoleCount("] SUCCESS (")).isEqualTo(commandLine ? 0 : 1);
        assertThat(consoleCount("Rerunning 1 failed job")).isEqualTo(commandLine ? 0 : 1);
        assertThat(runner.path("target/it/project/build.log.1").toFile().exists())
                .isEqualTo(!commandLine);
    }
}
