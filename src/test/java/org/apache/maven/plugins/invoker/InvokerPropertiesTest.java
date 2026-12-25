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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import org.apache.maven.shared.invoker.DefaultInvocationRequest;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.apache.maven.shared.invoker.InvocationRequest.ReactorFailureBehavior;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests the invoker properties facade.
 *
 * @author Benjamin Bentmann
 */
@ExtendWith(MockitoExtension.class)
class InvokerPropertiesTest {

    @Mock
    private InvocationRequest request;

    @Test
    void constructorNullSafe() {
        InvokerProperties facade = new InvokerProperties(null);
        assertThat(facade.getProperties()).isNotNull();
    }

    @Test
    void getInvokerProperty() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.get("undefined-key", 0)).isEmpty();

        props.setProperty("key", "value");
        assertThat(facade.get("key", 1)).hasValue("value");

        props.setProperty("key.1", "another-value");
        assertThat(facade.get("key", 1)).hasValue("another-value");
        assertThat(facade.get("key", 2)).hasValue("value");
    }

    @Test
    void getJobName() {
        Properties props = new Properties();
        final String jobName = "Build Job name";
        props.put("invoker.name", jobName);
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getJobName()).isEqualTo(jobName);
    }

    @Test
    void isExpectedResult() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.isExpectedResult(0, 0)).isTrue();
        assertThat(facade.isExpectedResult(1, 0)).isFalse();

        props.setProperty("invoker.buildResult", "success");
        assertThat(facade.isExpectedResult(0, 0)).isTrue();
        assertThat(facade.isExpectedResult(1, 0)).isFalse();

        props.setProperty("invoker.buildResult", "failure");
        assertThat(facade.isExpectedResult(0, 0)).isFalse();
        assertThat(facade.isExpectedResult(1, 0)).isTrue();
    }

    @Test
    void configureRequestEmptyProperties() {

        InvokerProperties facade = new InvokerProperties(null);

        facade.configureInvocation(request, 0);
        verifyNoInteractions(request);
    }

    @Test
    void configureRequestGoals() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.goals", "verify");
        facade.configureInvocation(request, 0);
        verify(request).setGoals(Collections.singletonList("verify"));
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.goals", "   ");
        facade.configureInvocation(request, 0);
        verify(request, never()).setGoals(anyList());
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.goals", "");
        facade.configureInvocation(request, 0);
        verify(request, never()).setGoals(anyList());
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.goals", "  clean , test   verify ");
        facade.configureInvocation(request, 0);
        verify(request).setGoals(Arrays.asList("clean", "test", "verify"));
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.clear();

        facade.setDefaultGoals(Arrays.asList("clean", "test"));
        facade.configureInvocation(request, 0);
        verify(request).setGoals(Arrays.asList("clean", "test"));
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestProfiles() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.profiles", "verify");
        facade.configureInvocation(request, 0);
        verify(request).setProfiles(Collections.singletonList("verify"));
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.profiles", "   ");
        facade.configureInvocation(request, 0);
        verify(request, never()).setProfiles(anyList());
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.profiles", "");
        facade.configureInvocation(request, 0);
        verify(request, never()).setProfiles(anyList());
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.profiles", "  clean , test   verify  ,");
        facade.configureInvocation(request, 0);
        verify(request).setProfiles(Arrays.asList("clean", "test", "verify"));
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.clear();
        facade.setDefaultProfiles(Arrays.asList("profile1", "profile2"));
        facade.configureInvocation(request, 0);
        verify(request).setProfiles(Arrays.asList("profile1", "profile2"));
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestProject() throws Exception {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        File tempPom = Files.createTempFile("maven-invoker-plugin-test", ".pom").toFile();
        try {
            File tempDir = tempPom.getParentFile();
            when(request.getBaseDirectory()).thenReturn(tempDir);

            props.setProperty("invoker.project", tempPom.getName());
            facade.configureInvocation(request, 0);
            verify(request).getBaseDirectory();
            verify(request).setBaseDirectory(tempDir);
            verify(request).setPomFile(tempPom);
            verifyNoMoreInteractions(request);
            clearInvocations(request);

            props.setProperty("invoker.project", "");
            facade.configureInvocation(request, 0);
            verifyNoInteractions(request);
        } finally {
            tempPom.delete();
        }
    }

    @Test
    void configureRequestMavenExecutable() {
        Properties props = new Properties();

        InvokerProperties facade = new InvokerProperties(props);
        File aDefExecutable = new File("defExecutable");
        facade.setDefaultMavenExecutable(aDefExecutable.toString());

        props.setProperty("invoker.mavenExecutable", "aPropExecutable");
        facade.configureInvocation(request, 0);
        verify(request).setMavenExecutable(new File("aPropExecutable"));
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.clear();

        facade.configureInvocation(request, 0);
        verify(request).setMavenExecutable(aDefExecutable);
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestMavenOpts() {
        Properties props = new Properties();

        InvokerProperties facade = new InvokerProperties(props);
        facade.setDefaultMavenOpts("-XxxDef");

        props.setProperty("invoker.mavenOpts", "-Xmx512m");
        facade.configureInvocation(request, 0);
        verify(request).setMavenOpts("-Xmx512m");
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.clear();

        facade.configureInvocation(request, 0);
        verify(request).setMavenOpts("-XxxDef");
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestLightweightForkedJvm() {
        Properties props = new Properties();
        props.setProperty("invoker.mavenOpts", "-Xmx512m");
        props.setProperty("invoker.lightweightForkedJvm", "true");
        InvokerProperties facade = new InvokerProperties(props);

        InvocationRequest invocationRequest = new DefaultInvocationRequest();
        facade.configureInvocation(invocationRequest, 0);

        assertThat(invocationRequest.getMavenOpts()).isEqualTo("-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xmx512m");
    }

    @Test
    void configureRequestLightweightForkedJvmDefault() {
        Properties props = new Properties();
        props.setProperty("invoker.mavenOpts", "-Xmx512m");
        props.setProperty("invoker.lightweightForkedJvm.2", "false");
        InvokerProperties facade = new InvokerProperties(props);
        facade.setDefaultLightweightForkedJvm(true);

        InvocationRequest firstRequest = new DefaultInvocationRequest();
        facade.configureInvocation(firstRequest, 1);
        InvocationRequest secondRequest = new DefaultInvocationRequest();
        facade.configureInvocation(secondRequest, 2);

        assertThat(firstRequest.getMavenOpts()).isEqualTo("-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xmx512m");
        assertThat(secondRequest.getMavenOpts()).isEqualTo("-Xmx512m");
    }

    @Test
    void configureRequestFailureBehavior() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.failureBehavior", ReactorFailureBehavior.FailNever.getLongOption());
        facade.configureInvocation(request, 0);
        verify(request).setReactorFailureBehavior(ReactorFailureBehavior.FailNever);

        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestFailureBehaviorUnKnownName() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.failureBehavior", "xxxUnKnown");

        assertThatCode(() -> facade.configureInvocation(request, 0))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("The string 'xxxUnKnown' can not be converted to enumeration.");

        verifyNoInteractions(request);
    }

    @Test
    void configureRequestRecursion() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.nonRecursive", "true");
        facade.configureInvocation(request, 0);
        verify(request).setRecursive(false);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.nonRecursive", "false");
        facade.configureInvocation(request, 0);
        verify(request).setRecursive(true);
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestOffline() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.offline", "true");
        facade.configureInvocation(request, 0);
        verify(request).setOffline(true);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.offline", "false");
        facade.configureInvocation(request, 0);
        verify(request).setOffline(false);
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureRequestDebug() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.debug", "true");
        facade.configureInvocation(request, 0);
        verify(request).setDebug(true);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.debug", "false");
        facade.configureInvocation(request, 0);
        verify(request).setDebug(false);
        verifyNoMoreInteractions(request);

        props.clear();

        facade.setDefaultDebug(true);
        facade.configureInvocation(request, 0);
        verify(request).setDebug(true);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        facade.setDefaultDebug(false);
        facade.configureInvocation(request, 0);
        verify(request).setDebug(false);
        verifyNoMoreInteractions(request);
        clearInvocations(request);
    }

    @Test
    void configureRequestQuiet() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.quiet", "true");
        facade.configureInvocation(request, 0);
        verify(request).setQuiet(true);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.setProperty("invoker.quiet", "false");
        facade.configureInvocation(request, 0);
        verify(request).setQuiet(false);
        verifyNoMoreInteractions(request);

        props.clear();

        facade.setDefaultQuiet(true);
        facade.configureInvocation(request, 0);
        verify(request).setQuiet(true);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        facade.setDefaultQuiet(false);
        facade.configureInvocation(request, 0);
        verify(request).setQuiet(false);
        verifyNoMoreInteractions(request);
        clearInvocations(request);
    }

    @Test
    void configureRequestTimeoutInSeconds() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.timeoutInSeconds", "5");
        facade.configureInvocation(request, 0);
        verify(request).setTimeoutInSeconds(5);
        verifyNoMoreInteractions(request);
        clearInvocations(request);

        props.clear();

        facade.setDefaultTimeoutInSeconds(3);
        facade.configureInvocation(request, 0);
        verify(request).setTimeoutInSeconds(3);
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureEnvironmentVariables() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.abcdef", "abcdf");
        props.setProperty("invoker.environmentVariables.KEY1.1", "value1.1");
        props.setProperty("invoker.environmentVariables.KEY1", "value1");
        props.setProperty("invoker.environmentVariables.KEY2", "value2");
        props.setProperty("invoker.environmentVariables.KEY2.1", "value2.1");
        props.setProperty("invoker.environmentVariables.KEY3", "value3");
        facade.configureInvocation(request, 0);
        verify(request).addShellEnvironment("KEY1", "value1");
        verify(request).addShellEnvironment("KEY2", "value2");
        verify(request).addShellEnvironment("KEY3", "value3");
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureEnvironmentVariablesWithIndex() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.abcdef", "abcdf");
        props.setProperty("invoker.environmentVariables.KEY1.1", "value1.1");
        props.setProperty("invoker.environmentVariables.KEY1", "value1");
        props.setProperty("invoker.environmentVariables.KEY2", "value2");
        props.setProperty("invoker.environmentVariables.KEY2.1", "value2.1");
        props.setProperty("invoker.environmentVariables.KEY3", "value3");
        facade.configureInvocation(request, 1);
        verify(request).addShellEnvironment("KEY1", "value1.1");
        verify(request).addShellEnvironment("KEY2", "value2.1");
        verify(request).addShellEnvironment("KEY3", "value3");
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureEnvironmentVariablesWithUnderscoreAndSingleLetterNames() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.environmentVariables._JAVA_OPTIONS", "-Dabc=def");
        props.setProperty("invoker.environmentVariables.X", "x");
        props.setProperty("invoker.environmentVariables.X.1", "x1");
        facade.configureInvocation(request, 1);
        verify(request).addShellEnvironment("_JAVA_OPTIONS", "-Dabc=def");
        verify(request).addShellEnvironment("X", "x1");
        verifyNoMoreInteractions(request);
    }

    @Test
    void configureUpdateSnapshots() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        props.setProperty("invoker.updateSnapshots", "true");
        facade.configureInvocation(request, 1);
        verify(request).setUpdateSnapshots(true);
        clearInvocations(request);
        props.clear();

        props.setProperty("invoker.updateSnapshots", "false");
        facade.configureInvocation(request, 1);
        verify(request).setUpdateSnapshots(false);

        verifyNoMoreInteractions(request);
    }

    @Test
    void configureUpdateSnapshotsDefault() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        facade.setDefaultUpdateSnapshots(true);
        facade.configureInvocation(request, 1);
        verify(request).setUpdateSnapshots(true);
        clearInvocations(request);

        facade.setDefaultUpdateSnapshots(false);
        facade.configureInvocation(request, 1);
        verify(request).setUpdateSnapshots(false);

        verifyNoMoreInteractions(request);
    }

    @Test
    void isInvocationDefined() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.isInvocationDefined(1)).isFalse();

        props.setProperty("invoker.goals", "install");
        assertThat(facade.isInvocationDefined(1)).isFalse();

        props.setProperty("invoker.goals.2", "install");
        assertThat(facade.isInvocationDefined(1)).isFalse();
        assertThat(facade.isInvocationDefined(2)).isTrue();
        assertThat(facade.isInvocationDefined(3)).isFalse();

        props.setProperty("invoker.goals.3", "install");
        assertThat(facade.isInvocationDefined(1)).isFalse();
        assertThat(facade.isInvocationDefined(2)).isTrue();
        assertThat(facade.isInvocationDefined(3)).isTrue();
        assertThat(facade.isInvocationDefined(4)).isFalse();
    }

    @Test
    void isSelectedDefined() {
        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.isSelectorDefined(1)).isFalse();

        props.setProperty("invoker.java.version", "1.6+");
        props.setProperty("invoker.maven.version", "3.0+");
        props.setProperty("invoker.os.family", "windows");
        assertThat(facade.isSelectorDefined(1)).isFalse();

        props.setProperty("selector.2.java.version", "1.6+");
        props.setProperty("selector.3.maven.version", "3.0+");
        props.setProperty("selector.4.os.family", "windows");
        assertThat(facade.isSelectorDefined(1)).isFalse();
        assertThat(facade.isSelectorDefined(2)).isTrue();
        assertThat(facade.isSelectorDefined(3)).isTrue();
        assertThat(facade.isSelectorDefined(4)).isTrue();
        assertThat(facade.isSelectorDefined(5)).isFalse();

        props.setProperty("selector.6.invoker.toolchain.jdk.version", "17");
        assertThat(facade.isSelectorDefined(6)).isTrue();
        assertThat(facade.isSelectorDefined(5)).isFalse();
    }

    @Test
    void getToolchainsForEmptyProperties() {

        Properties props = new Properties();
        InvokerProperties facade = new InvokerProperties(props);

        Collection<InvokerToolchain> toolchains = facade.getToolchains();
        assertThat(toolchains).isEmpty();

        toolchains = facade.getToolchains(1);
        assertThat(toolchains).isEmpty();
    }

    @Test
    void getToolchains() {
        Properties props = new Properties();
        props.put("invoker.toolchain.jdk.version", "11");
        InvokerProperties facade = new InvokerProperties(props);

        Collection<InvokerToolchain> toolchains = facade.getToolchains();
        assertThat(toolchains).hasSize(1);
        InvokerToolchain toolchain = toolchains.iterator().next();
        assertThat(toolchain.getType()).isEqualTo("jdk");
        assertThat(toolchain.getProvides()).containsExactlyEntriesOf(Collections.singletonMap("version", "11"));
    }

    @Test
    void getToolchainsWithIndex() {
        Properties props = new Properties();
        props.put("selector.1.invoker.toolchain.jdk.version", "11");
        InvokerProperties facade = new InvokerProperties(props);

        Collection<InvokerToolchain> toolchains = facade.getToolchains(1);
        assertThat(toolchains).hasSize(1);
        InvokerToolchain toolchain = toolchains.iterator().next();
        assertThat(toolchain.getType()).isEqualTo("jdk");
        assertThat(toolchain.getProvides()).containsExactlyEntriesOf(Collections.singletonMap("version", "11"));
    }

    @Test
    void defaultValueForUserPropertiesFileShouldBeReturned() {
        InvokerProperties facade = new InvokerProperties(new Properties());
        facade.setDefaultUserPropertiesFiles("test3.properties");

        assertThat(facade.getUserPropertiesFile(0)).isEqualTo("test3.properties");
    }

    @Test
    void userPropertiesFilesShouldBeUsed() {
        Properties props = new Properties();
        props.put("invoker.userPropertiesFile", "test1");
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getUserPropertiesFile(0)).isEqualTo("test1");
    }

    @Test
    void systemPropertiesFilesShouldBeUsed() {
        Properties props = new Properties();
        props.put("invoker.systemPropertiesFile", "test1");
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getUserPropertiesFile(0)).isEqualTo("test1");
    }

    @Test
    void userAndSystemPropertiesFilesShouldThrowException() {
        Properties props = new Properties();
        props.put("invoker.systemPropertiesFile", "test1");
        props.put("invoker.userPropertiesFile", "test2");
        InvokerProperties facade = new InvokerProperties(props);

        assertThatCode(() -> facade.getUserPropertiesFile(0))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "only one property 'invoker.userPropertiesFile' or 'invoker.systemPropertiesFile' can be used");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "goals",
                "goals.1",
                "java.version",
                "invoker.goal",
                "invoker.goals.0",
                "invoker.name.1",
                "invoker.java.version.1",
                "invoker.environmentVariables.my.variable",
                "invoker.postBuildHookScript",
                "selector.java.version",
                "selector.1.goals"
            })
    void unsupportedKeyShouldBeReported(String key) {
        Properties props = new Properties();
        props.put(key, "value");
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getUnsupportedKeys()).containsExactly(key);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "invoker.goals.1",
                "invoker.goals.12",
                "invoker.systemPropertiesFile",
                "selector.12.java.version",
                "selector.1.invoker.toolchain.jdk.version",
                "my.own.key"
            })
    void supportedAndForeignKeysShouldNotBeReported(String key) {
        Properties props = new Properties();
        props.put(key, "value");
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getUnsupportedKeys()).isEmpty();
    }

    @Test
    void documentedKeysShouldNotBeReported() throws Exception {
        Path page = new File(TestUtil.getBasedir(), "src/site/markdown/examples/invoker-properties.md").toPath();
        List<String> keys = Files.readAllLines(page).stream()
                // keys with a placeholder like <variableName> are no real keys
                .filter(line -> line.matches("[^#<\\s]+ = .+"))
                .map(line -> line.substring(0, line.indexOf(' ')))
                .collect(Collectors.toList());
        assertThat(keys).contains("invoker.goals", "invoker.ordinal", "selector.1.java.version");
        Properties props = new Properties();
        keys.forEach(key -> props.put(key, "value"));
        InvokerProperties facade = new InvokerProperties(props);

        assertThat(facade.getUnsupportedKeys()).isEmpty();
    }
}
