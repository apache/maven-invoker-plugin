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
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.codehaus.plexus.util.ReflectionUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.apache.maven.plugins.invoker.TestUtil.getBasedir;
import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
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
}
