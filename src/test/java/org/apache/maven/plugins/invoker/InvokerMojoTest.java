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
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.building.DefaultSettingsBuilderFactory;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.apache.maven.shared.invoker.InvocationResult;
import org.apache.maven.shared.invoker.Invoker;
import org.apache.maven.shared.scriptinterpreter.ScriptRunner;
import org.codehaus.plexus.util.ReflectionUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.apache.maven.plugins.invoker.TestUtil.getBasedir;
import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author Olivier Lamy
 * @since 18 nov. 07
 */
class InvokerMojoTest {

    private static final String DUMMY_PROJECT = "dummy" + File.separator + "pom.xml";
    private static final String WITH_POM_DIR_PROJECT = "with-pom-project-dir" + File.separator + "pom.xml";
    private static final String INTERPOLATION_PROJECT = "interpolation" + File.separator + "pom.xml";
    private static final String WITHOUT_POM_PROJECT = "without-pom-project-dir";

    private final InvokerMojo invokerMojo = new InvokerMojo(null, null, null, null);

    private MavenProject getMavenProject() {
        MavenProject mavenProject = new MavenProject();
        mavenProject.setFile(new File("target/foo.txt"));
        return mavenProject;
    }

    @Test
    void singleInvokerTest() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        String dirPath = getBasedir() + "/src/test/resources/unit";
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(dirPath));
        setVariableValueToObject(invokerMojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "interpolatorUtils", new InterpolatorUtils(mavenProject));
        setVariableValueToObject(invokerMojo, "invokerTest", "*dummy*");
        setVariableValueToObject(invokerMojo, "settings", new Settings());

        // when
        List<BuildJob> jobs = invokerMojo.getBuildJobs();

        // then
        assertThat(jobs).map(BuildJob::getProject).containsExactlyInAnyOrder(DUMMY_PROJECT);
    }

    @Test
    void multiInvokerTest() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        String dirPath = getBasedir() + "/src/test/resources/unit";
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(dirPath));
        setVariableValueToObject(invokerMojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "interpolatorUtils", new InterpolatorUtils(mavenProject));
        setVariableValueToObject(invokerMojo, "invokerTest", "*dummy*,*terpolatio*");
        setVariableValueToObject(invokerMojo, "settings", new Settings());

        // when
        List<BuildJob> jobs = invokerMojo.getBuildJobs();

        // then
        assertThat(jobs).map(BuildJob::getProject).containsExactlyInAnyOrder(DUMMY_PROJECT, INTERPOLATION_PROJECT);
    }

    @Test
    void fullPatternInvokerTest() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        String dirPath = getBasedir() + "/src/test/resources/unit";
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(dirPath));
        setVariableValueToObject(invokerMojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "interpolatorUtils", new InterpolatorUtils(mavenProject));
        setVariableValueToObject(invokerMojo, "invokerTest", "*");
        setVariableValueToObject(invokerMojo, "settings", new Settings());

        // when
        List<BuildJob> jobs = invokerMojo.getBuildJobs();

        // then
        assertThat(jobs)
                .map(BuildJob::getProject)
                .containsExactlyInAnyOrder(
                        DUMMY_PROJECT, WITH_POM_DIR_PROJECT, WITHOUT_POM_PROJECT, INTERPOLATION_PROJECT);
    }

    @Test
    void setupInProjectList() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        String dirPath = getBasedir() + "/src/test/resources/unit";
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(dirPath));
        setVariableValueToObject(invokerMojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "interpolatorUtils", new InterpolatorUtils(mavenProject));
        setVariableValueToObject(invokerMojo, "settings", new Settings());
        setVariableValueToObject(invokerMojo, "setupIncludes", Collections.singletonList("dum*/pom.xml"));

        // when
        List<BuildJob> jobs = invokerMojo.getBuildJobs();

        // then

        // we have all projects with pom.xml
        assertThat(jobs)
                .map(BuildJob::getProject)
                .containsExactlyInAnyOrder(DUMMY_PROJECT, WITH_POM_DIR_PROJECT, INTERPOLATION_PROJECT);

        // and we have one setup project
        assertThat(jobs)
                .filteredOn(job -> BuildJob.Type.SETUP.equals(job.getType()))
                .map(BuildJob::getProject)
                .containsExactlyInAnyOrder(DUMMY_PROJECT);
    }

    @Test
    void setupProjectIsFiltered() throws Exception {
        // given
        String dirPath = getBasedir() + "/src/test/resources/unit";
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(dirPath));
        setVariableValueToObject(invokerMojo, "invokerPropertiesFile", "invoker.properties");
        MavenProject mavenProject = getMavenProject();
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "interpolatorUtils", new InterpolatorUtils(mavenProject));
        setVariableValueToObject(invokerMojo, "settings", new Settings());
        setVariableValueToObject(invokerMojo, "setupIncludes", Collections.singletonList("dum*/pom.xml"));
        setVariableValueToObject(invokerMojo, "invokerTest", "*project-dir*");

        // when
        List<BuildJob> jobs = invokerMojo.getBuildJobs();

        // then

        // we have filtered projects
        assertThat(jobs).map(BuildJob::getProject).containsExactlyInAnyOrder(WITH_POM_DIR_PROJECT, WITHOUT_POM_PROJECT);

        // and we don't have a setup project
        assertThat(jobs)
                .filteredOn(job -> BuildJob.Type.SETUP.equals(job.getType()))
                .isEmpty();
    }

    @Test
    void alreadyCloned() {
        assertThat(AbstractInvokerMojo.alreadyCloned("dir", Collections.emptyList()))
                .isFalse();
        assertThat(AbstractInvokerMojo.alreadyCloned("dir", Collections.singletonList("dir")))
                .isTrue();
        assertThat(AbstractInvokerMojo.alreadyCloned("dir" + File.separator + "sub", Collections.singletonList("dir")))
                .isTrue();
        assertThat(AbstractInvokerMojo.alreadyCloned("dirs", Collections.singletonList("dir")))
                .isFalse();
    }

    @Test
    void rerunFailingTestsCountShouldBeUsedForWholeRun() throws Exception {
        // given
        setVariableValueToObject(invokerMojo, "rerunFailingTestsCount", 2);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when & then
        assertThat(invokerMojo.getRerunFailingTestsCount()).isEqualTo(2);
    }

    @Test
    void rerunFailingTestsCountShouldBeUsedForTestSelectedInConfiguration() throws Exception {
        // given
        setVariableValueToObject(invokerMojo, "rerunFailingTestsCount", 2);
        setVariableValueToObject(invokerMojo, "invokerTest", "*dummy*");
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when & then
        assertThat(invokerMojo.getRerunFailingTestsCount()).isEqualTo(2);
    }

    @Test
    void rerunFailingTestsCountShouldBeDisabledForTestSelectedOnCommandLine() throws Exception {
        // given
        Properties userProperties = new Properties();
        userProperties.setProperty("invoker.test", "*dummy*");

        setVariableValueToObject(invokerMojo, "rerunFailingTestsCount", 2);
        setVariableValueToObject(invokerMojo, "invokerTest", "*dummy*");
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(userProperties));

        // when & then
        assertThat(invokerMojo.getRerunFailingTestsCount()).isZero();
    }

    private MavenSession sessionWithUserProperties(Properties userProperties) {
        return sessionWithProperties(userProperties, new Properties());
    }

    private MavenSession sessionWithProperties(Properties userProperties, Properties systemProperties) {
        MavenSession session = mock(MavenSession.class);
        when(session.getUserProperties()).thenReturn(userProperties);
        when(session.getSystemProperties()).thenReturn(systemProperties);
        return session;
    }

    @Test
    void scriptTargetBytecodeParameterWinsOverCompilerProperties() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "17");
        mavenProject.getProperties().setProperty("maven.compiler.target", "11");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));
        setVariableValueToObject(invokerMojo, "scriptTargetBytecode", "8");

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo("8");
    }

    @Test
    void scriptTargetBytecodeFallsBackToMavenCompilerReleaseBeforeTarget() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "8");
        mavenProject.getProperties().setProperty("maven.compiler.target", "7");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo("8");
    }

    @Test
    void scriptTargetBytecodeFallsBackToMavenCompilerTargetProperty() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.target", "7");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo("7");
    }

    @Test
    void scriptTargetBytecodeUserPropertyWinsOverProjectProperty() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "7");
        Properties userProperties = new Properties();
        userProperties.setProperty("maven.compiler.release", "8");
        Properties systemProperties = new Properties();
        systemProperties.setProperty("maven.compiler.release", "7");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithProperties(userProperties, systemProperties));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then: -Dmaven.compiler.release on the command line wins, as it does for the Compiler Plugin
        assertThat(targetBytecode).isEqualTo("8");
    }

    @Test
    void scriptTargetBytecodeSystemPropertyWinsOverProjectProperty() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "7");
        Properties systemProperties = new Properties();
        systemProperties.setProperty("maven.compiler.release", "8");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithProperties(new Properties(), systemProperties));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo("8");
    }

    @Test
    void scriptTargetBytecodeIgnoresCompilerPropertyNewerThanRunningJdk() throws Exception {
        // given: a project that compiles for a newer Java than the one running Maven, for example with a toolchain
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "999");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isNull();
    }

    @Test
    void scriptTargetBytecodeDoesNotTryTargetWhenReleaseIsNewerThanRunningJdk() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", "999");
        mavenProject.getProperties().setProperty("maven.compiler.target", "8");
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"auto", "${undefined}"})
    void scriptTargetBytecodePassesOnLevelWithoutNumber(String level) throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", level);
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo(level);
    }

    @Test
    void scriptTargetBytecodeAcceptsLevelOfRunningJdk() throws Exception {
        // given
        String runningLevel = System.getProperty("java.specification.version");
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.release", runningLevel);
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo(runningLevel);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.8", "8"})
    void scriptTargetBytecodeAcceptsBothFormsOfJava8(String level) throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        mavenProject.getProperties().setProperty("maven.compiler.target", level);
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo(level);
    }

    @Test
    void scriptTargetBytecodeParameterIsUsedEvenWhenNewerThanRunningJdk() throws Exception {
        // given
        setVariableValueToObject(invokerMojo, "project", getMavenProject());
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));
        setVariableValueToObject(invokerMojo, "scriptTargetBytecode", "999");

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isEqualTo("999");
    }

    @Test
    void scriptTargetBytecodeIsUnsetWhenNeitherParameterNorPropertyIsPresent() throws Exception {
        // given
        MavenProject mavenProject = getMavenProject();
        setVariableValueToObject(invokerMojo, "project", mavenProject);
        setVariableValueToObject(invokerMojo, "session", sessionWithUserProperties(new Properties()));

        // when
        String targetBytecode = invokeHandleScriptRunnerAndGetGroovyTargetBytecode();

        // then
        assertThat(targetBytecode).isNull();
    }

    private String invokeHandleScriptRunnerAndGetGroovyTargetBytecode() throws Exception {
        Method method = AbstractInvokerMojo.class.getDeclaredMethod("handleScriptRunnerWithScriptClassPath");
        method.setAccessible(true);
        method.invoke(invokerMojo);

        Object scriptRunner = ReflectionUtils.getValueIncludingSuperclasses("scriptRunner", invokerMojo);
        Object scriptInterpreters = ReflectionUtils.getValueIncludingSuperclasses("scriptInterpreters", scriptRunner);
        Object groovyInterpreter = ((Map<?, ?>) scriptInterpreters).get("groovy");
        return (String) ReflectionUtils.getValueIncludingSuperclasses("targetBytecode", groovyInterpreter);
    }

    @Test
    void mergedSettingsAreWrittenInTheDeclaredEncoding() throws Exception {
        // given
        Server server = new Server();
        server.setId("server");
        server.setPassword("g\u0119\u015b");
        Settings settings = new Settings();
        // not UTF-8, so that the test does not depend on the platform default
        settings.setModelEncoding("ISO-8859-2");
        settings.addServer(server);

        // when
        Method method = AbstractInvokerMojo.class.getDeclaredMethod("writeMergedSettingsFile", Settings.class);
        method.setAccessible(true);
        File settingsFile = (File) method.invoke(invokerMojo, settings);

        // then
        try {
            assertThat(settingsFile)
                    .content(Charset.forName("ISO-8859-2"))
                    .contains("encoding=\"ISO-8859-2\"", "<password>g\u0119\u015b</password>");
        } finally {
            Files.delete(settingsFile.toPath());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void settingsFilesAreDeletedAfterTheBuilds(boolean cloneProjects, @TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        Path customSettingsFile = tempDir.resolve("custom-settings.xml");
        Files.write(customSettingsFile, "<settings/>".getBytes(StandardCharsets.UTF_8));
        createProject(projects.resolve("project"), customSettingsFile.toString());
        Path copyForScripts = (cloneProjects ? projects : tempDir).resolve("interpolated-custom-settings.xml");

        Map<File, Boolean> usedSettingsFiles = new ConcurrentHashMap<>();
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenAnswer(invocation -> {
            File used = ((InvocationRequest) invocation.getArgument(0)).getUserSettingsFile();
            usedSettingsFiles.put(used, used.isFile() && Files.isRegularFile(copyForScripts));
            InvocationResult result = mock(InvocationResult.class);
            // the first build fails and is run again
            when(result.getExitCode()).thenReturn(usedSettingsFiles.size() == 1 ? 1 : 0);
            return result;
        });

        InvokerMojo mojo = createMojo(invoker, tempDir);
        setVariableValueToObject(mojo, "cloneProjectsTo", cloneProjects ? projects.toFile() : null);
        setVariableValueToObject(mojo, "rerunFailingTestsCount", 1);
        MavenSession session = mock(MavenSession.class);
        when(session.getUserProperties()).thenReturn(new Properties());
        setVariableValueToObject(mojo, "session", session);
        BuildJob buildJob = new BuildJob("project");

        // when
        mojo.runBuildsWithRetry(projects.toFile(), Collections.singletonList(buildJob), 1);

        // then
        assertThat(buildJob.getFailureMessage()).isNull();
        assertThat(usedSettingsFiles).hasSize(2).allSatisfy((file, existedDuringTheBuild) -> {
            assertThat(existedDuringTheBuild).isTrue();
            assertThat(file).doesNotExist();
        });
        assertThat(copyForScripts).doesNotExist();
        assertThat(customSettingsFile).exists();
    }

    @Test
    void settingsFileOfThePluginIsKeptUntilTheLastBuild(@TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        Files.createDirectories(projects.resolve("a"));
        Files.createDirectories(projects.resolve("b"));
        Path pluginSettingsFile = tempDir.resolve("settings.xml");
        Files.write(pluginSettingsFile, "<settings/>".getBytes(StandardCharsets.UTF_8));
        List<Boolean> existedDuringTheBuild = new ArrayList<>();
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenAnswer(invocation -> {
            InvocationRequest request = invocation.getArgument(0);
            existedDuringTheBuild.add(request.getUserSettingsFile().isFile());
            return mock(InvocationResult.class);
        });
        InvokerMojo mojo = createMojo(invoker, tempDir);
        setVariableValueToObject(mojo, "settingsFile", pluginSettingsFile.toFile());

        // when
        mojo.runBuildsWithRetry(projects.toFile(), Arrays.asList(new BuildJob("a"), new BuildJob("b")), 1);

        // then
        assertThat(existedDuringTheBuild).containsExactly(true, true);
    }

    @Test
    void filesNextToTheSettingsFileAreKept(@TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        Path customSettingsFile = tempDir.resolve("settings.xml");
        Files.write(customSettingsFile, "<settings/>".getBytes(StandardCharsets.UTF_8));
        Path otherSettingsFile = tempDir.resolve("interpolated-settings.xml");
        Files.write(otherSettingsFile, "<settings><!-- other --></settings>".getBytes(StandardCharsets.UTF_8));
        createProject(projects.resolve("project"), customSettingsFile.toString());
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenReturn(mock(InvocationResult.class));
        BuildJob buildJob = new BuildJob("project");

        // when
        createMojo(invoker, tempDir).runBuildsWithRetry(projects.toFile(), Collections.singletonList(buildJob), 1);

        // then
        assertThat(buildJob.getFailureMessage()).isNull();
        assertThat(otherSettingsFile).hasContent("<settings><!-- other --></settings>");
    }

    @Test
    void settingsFileCanBeAFileNameWithoutDirectory(@TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        // any XML file in the working directory
        createProject(projects.resolve("project"), "pom.xml");
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenReturn(mock(InvocationResult.class));
        BuildJob buildJob = new BuildJob("project");

        // when
        createMojo(invoker, tempDir).runBuildsWithRetry(projects.toFile(), Collections.singletonList(buildJob), 1);

        // then
        assertThat(buildJob.getFailureMessage()).isNull();
        verify(invoker).execute(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void parallelBuildsUseTheirOwnSettingsFile(boolean pluginSettings, @TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        List<BuildJob> buildJobs = new ArrayList<>();
        for (String name : new String[] {"a", "b"}) {
            Path customSettingsFile = projects.resolve(name).resolve("settings.xml");
            createProject(projects.resolve(name), customSettingsFile.toString());
            Files.write(
                    customSettingsFile,
                    ("<settings><!-- " + name + " --></settings>").getBytes(StandardCharsets.UTF_8));
            buildJobs.add(new BuildJob(name));
        }
        // a project without its own settings file uses the one of the plugin or the user settings
        Files.createDirectories(projects.resolve("c"));
        buildJobs.add(new BuildJob("c"));
        Path pluginSettingsFile = tempDir.resolve("settings.xml");
        Files.write(pluginSettingsFile, "<settings><!-- plugin --></settings>".getBytes(StandardCharsets.UTF_8));

        Map<String, String> usedSettings = new ConcurrentHashMap<>();
        CyclicBarrier allStarted = new CyclicBarrier(3);
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenAnswer(invocation -> {
            InvocationRequest request = invocation.getArgument(0);
            allStarted.await(30, TimeUnit.SECONDS);
            byte[] content = Files.readAllBytes(request.getUserSettingsFile().toPath());
            usedSettings.put(request.getBaseDirectory().getName(), new String(content, StandardCharsets.UTF_8));
            return mock(InvocationResult.class);
        });

        InvokerMojo mojo = createMojo(invoker, tempDir);
        setVariableValueToObject(mojo, "settingsFile", pluginSettings ? pluginSettingsFile.toFile() : null);
        setVariableValueToObject(mojo, "settings", settingsWithServer("user"));
        setVariableValueToObject(mojo, "cloneProjectsTo", projects.toFile());

        // when
        mojo.runBuildsWithRetry(projects.toFile(), buildJobs, 3);

        // then
        assertThat(buildJobs)
                .allSatisfy(job -> assertThat(job.getFailureMessage()).isNull());
        assertThat(usedSettings)
                .containsOnlyKeys("a", "b", "c")
                .hasEntrySatisfying("a", settings -> assertThat(settings).contains("<!-- a -->"))
                .hasEntrySatisfying("b", settings -> assertThat(settings).contains("<!-- b -->"))
                .hasEntrySatisfying(
                        "c",
                        settings ->
                                assertThat(settings).contains(pluginSettings ? "<!-- plugin -->" : "<id>user</id>"));
    }

    @Test
    void settingsFileOfAProjectIsMergedWithTheUserSettings(@TempDir Path tempDir) throws Exception {
        // given
        Path projects = tempDir.resolve("projects");
        Path customSettingsFile = tempDir.resolve("settings.xml");
        Files.write(
                customSettingsFile,
                "<settings><servers><server><id>project</id></server></servers></settings>"
                        .getBytes(StandardCharsets.UTF_8));
        createProject(projects.resolve("project"), customSettingsFile.toString());

        List<String> usedSettings = new ArrayList<>();
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenAnswer(invocation -> {
            InvocationRequest request = invocation.getArgument(0);
            byte[] content = Files.readAllBytes(request.getUserSettingsFile().toPath());
            usedSettings.add(new String(content, StandardCharsets.UTF_8));
            return mock(InvocationResult.class);
        });

        InvokerMojo mojo = createMojo(invoker, tempDir);
        setVariableValueToObject(mojo, "settings", settingsWithServer("user"));
        setVariableValueToObject(mojo, "mergeUserSettings", true);
        BuildJob buildJob = new BuildJob("project");

        // when
        mojo.runBuildsWithRetry(projects.toFile(), Collections.singletonList(buildJob), 1);

        // then
        assertThat(buildJob.getFailureMessage()).isNull();
        assertThat(usedSettings).singleElement().asString().contains("<id>project</id>", "<id>user</id>");
    }

    @Test
    void settingsCopyIsKeptUntilTheLastMojoInstanceIsFinished(@TempDir Path tempDir) throws Exception {
        // given: two modules of a parallel reactor name the same settings file
        Path projects = tempDir.resolve("projects");
        Files.createDirectories(projects.resolve("a"));
        Files.createDirectories(projects.resolve("b"));
        Path pluginSettingsFile = tempDir.resolve("settings.xml");
        Files.write(pluginSettingsFile, "<settings/>".getBytes(StandardCharsets.UTF_8));
        Path copyForScripts = tempDir.resolve("interpolated-settings.xml");
        CountDownLatch aInBuild = new CountDownLatch(1);
        CountDownLatch bInBuild = new CountDownLatch(1);
        CountDownLatch aFinished = new CountDownLatch(1);
        AtomicBoolean copyExistedForB = new AtomicBoolean();

        Invoker invokerA = mock(Invoker.class);
        when(invokerA.execute(any())).thenAnswer(invocation -> {
            aInBuild.countDown();
            assertThat(bInBuild.await(30, TimeUnit.SECONDS)).isTrue();
            return mock(InvocationResult.class);
        });
        Invoker invokerB = mock(Invoker.class);
        when(invokerB.execute(any())).thenAnswer(invocation -> {
            bInBuild.countDown();
            assertThat(aFinished.await(30, TimeUnit.SECONDS)).isTrue();
            copyExistedForB.set(Files.isRegularFile(copyForScripts));
            return mock(InvocationResult.class);
        });
        InvokerMojo mojoA = createMojo(invokerA, tempDir);
        InvokerMojo mojoB = createMojo(invokerB, tempDir);
        Log logB = mock(Log.class);
        mojoB.setLog(logB);
        setVariableValueToObject(mojoA, "settingsFile", pluginSettingsFile.toFile());
        setVariableValueToObject(mojoB, "settingsFile", pluginSettingsFile.toFile());

        // when
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> a = executor.submit(() -> {
                mojoA.runBuildsWithRetry(projects.toFile(), Collections.singletonList(new BuildJob("a")), 1);
                aFinished.countDown();
                return null;
            });
            assertThat(aInBuild.await(30, TimeUnit.SECONDS)).isTrue();
            mojoB.runBuildsWithRetry(projects.toFile(), Collections.singletonList(new BuildJob("b")), 1);
            a.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        // then
        assertThat(copyExistedForB).isTrue();
        verify(logB, never()).warn(contains("Not replacing"));
        assertThat(copyForScripts).doesNotExist();
    }

    @Test
    void partlyWrittenSettingsFileIsDeleted() throws Exception {
        // given
        Settings settings = new Settings();
        settings.setModelEncoding("no-such-encoding");
        Method method = AbstractInvokerMojo.class.getDeclaredMethod("writeMergedSettingsFile", Settings.class);
        method.setAccessible(true);
        assertThatThrownBy(() -> method.invoke(invokerMojo, settings))
                .hasCauseInstanceOf(UnsupportedEncodingException.class);
        Set<?> files = new HashSet<>(
                (Set<?>) ReflectionUtils.getValueIncludingSuperclasses("temporarySettingsFiles", invokerMojo));

        assertThat(files).hasSize(1).allSatisfy(file -> assertThat((File) file).exists());

        // when
        invokerMojo.deleteTemporarySettingsFiles();

        // then
        assertThat(files).allSatisfy(file -> assertThat((File) file).doesNotExist());
    }

    @Test
    void parallelThreadsSettings() throws Exception {
        Object[][] testValues = {
            {"4", 4},
            {"1C", Runtime.getRuntime().availableProcessors()},
            {"2.5C", (int) (Double.parseDouble("2.5") * Runtime.getRuntime().availableProcessors())}
        };

        for (Object[] testValue : testValues) {
            String parallelThreads = (String) testValue[0];
            int expectedParallelThreads = (Integer) testValue[1];

            setVariableValueToObject(invokerMojo, "parallelThreads", parallelThreads);

            assertThat(expectedParallelThreads).isEqualTo(invokerMojo.getParallelThreadsCount());
        }
    }

    @Test
    void skipInvocationReturnsBeforeAnythingIsRun(@TempDir Path tempDir) throws Exception {
        File reportsDirectory = tempDir.resolve("invoker-reports").toFile();
        setVariableValueToObject(invokerMojo, "skipInvocation", true);
        setVariableValueToObject(invokerMojo, "reportsDirectory", reportsDirectory);
        setVariableValueToObject(invokerMojo, "projectsDirectory", new File(getBasedir(), "src/test/resources/unit"));

        // no project, invoker or settings are set, so any attempt to run a build would fail
        invokerMojo.execute();

        assertThat(reportsDirectory).doesNotExist();
    }

    @Test
    void warnsOnceForEachScriptVariableTheScriptsGetPerRun() throws Exception {
        Log log = mock(Log.class);
        invokerMojo.setLog(log);
        Map<String, String> scriptVariables = new LinkedHashMap<>();
        for (String name : new String[] {"basedir", "scriptdir", "context", "buildLog", "job"}) {
            scriptVariables.put(name, "x");
        }
        scriptVariables.put("localRepositoryPath", "x");
        scriptVariables.put("mavenVersion", "x");
        scriptVariables.put("myOwn", "x");
        setVariableValueToObject(invokerMojo, "scriptVariables", scriptVariables);

        invokerMojo.warnAboutOverriddenScriptVariables();

        for (String name : new String[] {"basedir", "scriptdir", "context", "buildLog", "job"}) {
            verify(log, times(1)).warn(contains("'" + name + "' is ignored"));
        }
        verify(log, times(5)).warn(anyString());
    }

    @Test
    void doesNotWarnForOtherScriptVariables() throws Exception {
        Log log = mock(Log.class);
        invokerMojo.setLog(log);
        Map<String, String> scriptVariables = new LinkedHashMap<>();
        scriptVariables.put("localRepositoryPath", "x");
        scriptVariables.put("myOwn", "x");
        setVariableValueToObject(invokerMojo, "scriptVariables", scriptVariables);

        invokerMojo.warnAboutOverriddenScriptVariables();

        verify(log, never()).warn(anyString());
    }

    @Test
    void warnsOnceForEachFileWithUnsupportedInvokerProperties(@TempDir Path tempDir) throws Exception {
        MojoRunner runner = new MojoRunner(tempDir)
                .withProject("group/project1")
                .withProject("group/project2")
                .withProject("project3")
                .withFile("src/it/group/invoker.properties", "goals = verify\ninvoker.goals = verify\n")
                .withFile("src/it/group/project1/invoker.properties", "selector.1.goals = a\ninvoker.goal = b\n")
                .withFile("src/it/project3/invoker.properties", "invoker.goals = verify\n");

        runner.execute("run", "<pomIncludes><pomInclude>**/pom.xml</pomInclude></pomIncludes>");

        assertThat(runner.getConsole())
                .filteredOn(line -> line.contains("unsupported keys"))
                .containsExactly(
                        "[WARNING] Ignoring unsupported keys in " + runner.path("src/it/group/invoker.properties")
                                + ": goals",
                        "[WARNING] Ignoring unsupported keys in "
                                + runner.path("src/it/group/project1/invoker.properties")
                                + ": invoker.goal, selector.1.goals");
    }

    private static void createProject(Path directory, String settingsFile) throws IOException {
        Files.createDirectories(directory);
        Properties invokerProperties = new Properties();
        invokerProperties.setProperty("invoker.settingsFile", settingsFile);
        try (OutputStream out = Files.newOutputStream(directory.resolve("invoker.properties"))) {
            invokerProperties.store(out, null);
        }
    }

    private static Settings settingsWithServer(String id) {
        Server server = new Server();
        server.setId(id);
        Settings settings = new Settings();
        settings.addServer(server);
        return settings;
    }

    private InvokerMojo createMojo(Invoker invoker, Path directory) throws Exception {
        MavenProject mavenProject = getMavenProject();
        InvokerMojo mojo = new InvokerMojo(
                invoker, new DefaultSettingsBuilderFactory().newInstance(), null, new InterpolatorUtils(mavenProject));
        setVariableValueToObject(mojo, "project", mavenProject);
        setVariableValueToObject(mojo, "settings", new Settings());
        setVariableValueToObject(mojo, "invokerPropertiesFile", "invoker.properties");
        setVariableValueToObject(
                mojo, "projectsDirectory", directory.resolve("projects").toFile());
        setVariableValueToObject(mojo, "localRepositoryPath", directory.toFile());
        setVariableValueToObject(mojo, "disableReports", true);
        setVariableValueToObject(mojo, "actualMavenVersion", "3.9.0");
        setVariableValueToObject(mojo, "scriptRunner", mock(ScriptRunner.class));
        setVariableValueToObject(mojo, "goals", Collections.singletonList("validate"));
        return mojo;
    }
}
