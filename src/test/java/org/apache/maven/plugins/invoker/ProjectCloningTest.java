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
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Properties;

import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Settings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.apache.maven.plugins.invoker.TestUtil.getBasedir;
import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Tests the cloning of IT projects into {@code cloneProjectsTo} and the filtering of their POMs.
 */
class ProjectCloningTest {

    private static final String CLONE = "<cloneProjectsTo>${project.build.directory}/it</cloneProjectsTo>";

    /** Latin-1 symbols and umlauts, escaped so that the build's source encoding does not matter. */
    private static final String LATIN1_CHARS = "\u00a9\u00ae\u00c4\u00d6\u00dc\u00e4\u00f6\u00fc\u00df";

    private static final File FILTERING = new File(getBasedir(), "src/test/resources/filtering");

    @TempDir
    Path tempDir;

    private final InvokerMojo mojo = new InvokerMojo(null, null, null, null);

    private File outerBasedir;

    private File cloneTo;

    @BeforeEach
    void setUp() throws Exception {
        outerBasedir = tempDir.resolve("outer").toFile();
        cloneTo = tempDir.resolve("outer/target/it").toFile();

        // the project that configures the invoker plugin, its values feed the filtering of the cloned IT projects
        MavenProject project = new MavenProject();
        project.setGroupId("org.apache.maven.plugins.invoker");
        project.setArtifactId("outer-project");
        project.setVersion("1.0-SNAPSHOT");
        project.setName("PASSED");
        project.setFile(new File(outerBasedir, "pom.xml"));
        project.getModel().getProperties().setProperty("propertyFromPropertiesSection", "PROPERTY-FROM-POM");
        project.getModel().getProperties().setProperty("itProperty", "FAILED");

        Settings settings = new Settings();
        settings.setLocalRepository(tempDir.resolve("local-repo").toString());

        setVariableValueToObject(mojo, "project", project);
        setVariableValueToObject(mojo, "settings", settings);
        setVariableValueToObject(mojo, "cloneProjectsTo", cloneTo);
    }

    private void cloneFrom(String projectsDirectory, String... projectPaths) throws Exception {
        setVariableValueToObject(mojo, "projectsDirectory", new File(FILTERING, projectsDirectory));
        mojo.cloneProjects(Arrays.asList(projectPaths));
    }

    private String read(String path, Charset charset) throws Exception {
        return new String(Files.readAllBytes(new File(cloneTo, path).toPath()), charset);
    }

    @Test
    void pomIsFilteredWithTheDocumentedPrecedence() throws Exception {
        Properties filterProperties = new Properties();
        filterProperties.setProperty("propertyFromPluginConfig", "PROPERTY-FROM-PLUGIN-CONFIG");
        filterProperties.setProperty("project-is-not-the-pom.version", "PASSED");
        filterProperties.setProperty("project.name", "FAILED");
        filterProperties.setProperty("itProperty", "PASSED");
        filterProperties.setProperty("project.nonExistingPomValue", "PASSED");
        filterProperties.setProperty("basedir", "FAILED");
        filterProperties.setProperty("baseurl", "FAILED");
        filterProperties.setProperty("localRepository", "FAILED");
        setVariableValueToObject(mojo, "filterProperties", filterProperties);

        cloneFrom("pom-filtering", "project/pom.xml");

        String xml = read("project/pom.xml", StandardCharsets.UTF_8);
        // Maven expressions are left for Maven itself
        assertThat(xml).contains("<prop0>${project.version}</prop0>");
        assertThat(xml).contains("<prop1>1.0-SNAPSHOT</prop1>");
        assertThat(xml).contains("<prop2>PROPERTY-FROM-PLUGIN-CONFIG</prop2>");
        assertThat(xml).contains("<prop3>PROPERTY-FROM-POM</prop3>");
        // the prefix matters, project-is-not-the-pom.version is not project.version
        assertThat(xml).contains("<prop4>PASSED</prop4>");
        // values of the POM precede filterProperties
        assertThat(xml).contains("<prop5>PASSED</prop5>");
        assertThat(xml).contains("<prop6>PASSED</prop6>");
        // filterProperties precede the properties of the POM
        assertThat(xml).contains("<prop7>PASSED</prop7>");
        // project.* falls back to filterProperties when the POM has no such value
        assertThat(xml).contains("<prop8>PASSED</prop8>");
        // built-in values are not overridden by filterProperties
        assertThat(xml).contains("<prop9>" + outerBasedir.getAbsolutePath() + "</prop9>");
        assertThat(xml).containsPattern("<prop10>file:///[^<]+</prop10>");
        assertThat(xml).contains("<prop11>" + tempDir.resolve("local-repo") + "</prop11>");
        assertThat(xml).containsPattern("<prop12>file:///[^<]+</prop12>");
        assertThat(xml).doesNotContain("FAILED").doesNotContain("@");
    }

    @ParameterizedTest
    @CsvSource({"latin-1, ISO-8859-1", "utf-8, UTF-8"})
    void pomKeepsItsEncodingWhileFiltering(String project, String encoding) throws Exception {
        Properties filterProperties = new Properties();
        filterProperties.setProperty("latin1Chars", LATIN1_CHARS);
        setVariableValueToObject(mojo, "filterProperties", filterProperties);

        cloneFrom("pom-filtering-encoding", project + "/pom.xml");

        String xml = read(project + "/pom.xml", Charset.forName(encoding));
        assertThat(xml).contains("<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>");
        assertThat(xml).contains("<prop0>" + LATIN1_CHARS + "</prop0>");
        assertThat(xml).contains("<prop1>" + LATIN1_CHARS + "</prop1>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"project/pom.xml", "no-pom-project"})
    void mavenExtensionsAreFiltered(String projectPath) throws Exception {
        // 'project' has a pom.xml, 'no-pom-project' has none: in both cases .mvn/extensions.xml must be filtered
        cloneFrom("extensions", projectPath);

        String project = projectPath.split("/")[0];
        File extensions = new File(cloneTo, project + "/.mvn/extensions.xml");
        assertThat(extensions).as("filtered extensions.xml").isFile();
        String xml = read(project + "/.mvn/extensions.xml", StandardCharsets.UTF_8);
        assertThat(xml)
                .contains("<groupId>org.apache.maven.plugins.invoker</groupId>")
                .contains("<artifactId>outer-project</artifactId>")
                .contains("<version>1.0-SNAPSHOT</version>")
                .doesNotContain("@project.groupId@")
                .doesNotContain("@project.artifactId@")
                .doesNotContain("@project.version@");
    }

    private MojoRunner runner() throws Exception {
        return new MojoRunner(Files.createDirectories(tempDir.resolve("runner")));
    }

    @Test
    void cloneDirectoryIsCleanedAndGetsADotMvnDirectory() throws Exception {
        MojoRunner runner = runner().withProject("project").withFile("target/it/project/foobar.log", "stale");
        assertThat(runner.path("src/it/project/.mvn")).doesNotExist();

        runner.execute("run", CLONE);

        assertThat(runner.path("target/it/project/pom.xml")).isRegularFile();
        assertThat(runner.path("target/it/project/foobar.log")).doesNotExist();
        assertThat(runner.path("target/it/project/.mvn")).isDirectory();
    }

    @Test
    void projectsOfAPluginAreClonedByDefault() throws Exception {
        MojoRunner runner = runner().withProject("project");
        runner.getProject().setPackaging("maven-plugin");

        runner.execute("run", "<cloneProjectsTo/>");

        assertThat(runner.path("target/its/project/build.log")).isRegularFile();
        assertThat(runner.path("src/it/project/build.log")).doesNotExist();
    }

    @Test
    void projectsOfAPluginAreClonedToTheConfiguredDirectory() throws Exception {
        MojoRunner runner = runner().withProject("project");
        runner.getProject().setPackaging("maven-plugin");

        runner.execute("run", CLONE);

        assertThat(runner.path("target/it/project/build.log")).isRegularFile();
        assertThat(runner.path("target/its")).doesNotExist();
    }

    @Test
    void projectsAreBuiltInPlaceByDefault() throws Exception {
        MojoRunner runner = runner().withProject("project");

        runner.execute("run", "<cloneProjectsTo/>");

        assertThat(runner.path("target/its")).doesNotExist();
        assertThat(runner.path("target/it")).doesNotExist();
        assertThat(runner.path("src/it/project/build.log")).isRegularFile();
    }

    @Test
    void nestedProjectsAndEmptyDirectoriesAreCloned() throws Exception {
        MojoRunner runner =
                runner().withProject("module").withProject("module-1").withProject("module-1/sub-module");
        Files.createDirectories(runner.path("src/it/module-1/empty-dir"));

        runner.execute("run", CLONE + "<pomIncludes><pomInclude>**/pom.xml</pomInclude></pomIncludes>");

        assertThat(runner.path("target/it/module/pom.xml")).isRegularFile();
        assertThat(runner.path("target/it/module-1/pom.xml")).isRegularFile();
        assertThat(runner.path("target/it/module-1/empty-dir")).isDirectory();
        assertThat(runner.path("target/it/module-1/sub-module/pom.xml")).isRegularFile();
        assertThat(runner.getInvokedProjects()).containsExactlyInAnyOrder("module", "module-1", "sub-module");
    }

    @Test
    void projectIsClonedAfterOneWhoseNameIsItsPrefix() throws Exception {
        Path projects = tempDir.resolve("projects");
        for (String project : new String[] {"module", "module-1"}) {
            Files.createDirectories(projects.resolve(project));
            Files.write(projects.resolve(project + "/pom.xml"), "<project/>".getBytes(StandardCharsets.UTF_8));
        }
        setVariableValueToObject(mojo, "projectsDirectory", projects.toFile());

        // the order matters, "module" must not count as a parent directory of "module-1"
        mojo.cloneProjects(Arrays.asList("module/pom.xml", "module-1/pom.xml"));

        assertThat(new File(cloneTo, "module/pom.xml")).isFile();
        assertThat(new File(cloneTo, "module-1/pom.xml")).isFile();
    }

    @Test
    void parentsAndModulesAreFilteredWithTheProject() throws Exception {
        MojoRunner runner = runner().withProjects("pom-filtering-reactor");

        runner.execute("run", CLONE);

        assertThat(runner.getInvokedProjects()).containsExactly("mod2-parent");
        for (String project : new String[] {"", "/mod1", "/mod1-parent", "/mod2", "/mod3"}) {
            assertThat(runner.read("target/it/mod2-parent" + project + "/pom.xml"))
                    .contains("<prop0>outer-project</prop0>");
        }
        // not a part of the reactor
        assertThat(runner.read("target/it/mod2-parent/mod1/src/it/pom.xml"))
                .contains("<prop0>@pom.artifactId@</prop0>");
    }

    @Test
    void symbolicLinksAreClonedAsLinks() throws Exception {
        MojoRunner runner = runner().withProject("project").withFile("src/it/project/test.txt", "");
        Path source = runner.path("src/it/project");
        Files.createDirectory(source.resolve("testDir"));
        try {
            Files.createSymbolicLink(source.resolve("testDirLink"), Paths.get("testDir"));
            Files.createSymbolicLink(source.resolve("testLink.txt"), Paths.get("test.txt"));
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "the file system does not support symbolic links: " + e);
        }

        runner.execute("run", CLONE);

        Path clone = runner.path("target/it/project");
        assertThat(Files.readSymbolicLink(clone.resolve("testDirLink"))).isEqualTo(Paths.get("testDir"));
        assertThat(Files.readSymbolicLink(clone.resolve("testLink.txt"))).isEqualTo(Paths.get("test.txt"));
    }
}
