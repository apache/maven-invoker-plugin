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
import java.util.List;
import java.util.stream.Collectors;

import org.apache.maven.plugins.invoker.model.BuildJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which projects are built, in which order, and what the report says about them.
 */
class JobSelectionTest {

    private static final String CLONE = "<cloneProjectsTo>${project.build.directory}/it</cloneProjectsTo>";

    @TempDir
    Path tempDir;

    private MojoRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        runner = new MojoRunner(tempDir);
    }

    @Test
    void setupProjectsAreBuiltFirstInTheOrderOfTheirOrdinals() throws Exception {
        for (int i = 1; i <= 6; i++) {
            runner.withProject("project" + i);
        }
        runner.withFile("src/it/project3/invoker.properties", "invoker.ordinal=100\n")
                .withFile("src/it/project6/invoker.properties", "invoker.ordinal=2\n");

        runner.execute(
                "run",
                CLONE + "<setupIncludes><setupInclude>project3</setupInclude><setupInclude>project6</setupInclude>"
                        + "</setupIncludes>");

        List<String> starts = runner.getConsole().stream()
                .filter(line -> line.endsWith("] starting"))
                .collect(Collectors.toList());
        assertThat(starts)
                .hasSize(6)
                .doesNotHaveDuplicates()
                .startsWith(
                        "[INFO] [project3" + File.separator + "pom.xml] starting",
                        "[INFO] [project6" + File.separator + "pom.xml] starting");
    }

    @Test
    void reportHasTheNameDescriptionAndTimesOfTheJob() throws Exception {
        runner.withProject("project")
                .withFile("src/it/project/invoker.properties", "invoker.name = Foo\ninvoker.description = good foo\n")
                .withForkedMaven(request -> {
                    Thread.sleep(20);
                    return 0;
                });

        runner.execute("run", CLONE);

        BuildJob report = runner.report("project");
        assertThat(report.getName()).isEqualTo("Foo");
        assertThat(report.getDescription()).isEqualTo("good foo");
        assertThat(report.getStartTime()).matches("\\d{4}-\\d{2}-\\d{2}T.+Z");
        assertThat(report.getMavenTime()).isPositive();
    }

    @Test
    void settingsFileIsNotTakenForAProject() throws Exception {
        runner.withProject("project").withFile("src/it/settings.xml", "<settings/>");

        // the pattern matches the settings.xml, too
        runner.execute(
                "run",
                "<pomIncludes><pomInclude>*</pomInclude></pomIncludes><settingsFile>src/it/settings.xml</settingsFile>");

        assertThat(runner.getInvokedProjects()).containsExactly("project");
        assertThat(runner.getConsole())
                .filteredOn(line -> line.endsWith("] starting"))
                .hasSize(1);
    }
}
