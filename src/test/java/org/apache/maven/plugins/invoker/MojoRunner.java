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
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import org.apache.commons.io.FileUtils;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.PluginParameterExpressionEvaluator;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptorBuilder;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.apache.maven.plugins.invoker.model.io.xpp3.BuildJobXpp3Reader;
import org.apache.maven.project.MavenProject;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.apache.maven.shared.invoker.InvocationResult;
import org.apache.maven.shared.invoker.Invoker;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.component.configurator.BasicComponentConfigurator;
import org.codehaus.plexus.configuration.PlexusConfiguration;
import org.codehaus.plexus.configuration.xml.XmlPlexusConfiguration;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Executes the invoker goals in this JVM, for tests that do not depend on what the forked Maven does. A mojo gets its
 * parameters the way Maven sets them: from a <code>&lt;configuration&gt;</code> in XML, the user properties and the
 * defaults of the generated plugin descriptor. Only the {@link Invoker}, which would fork Maven, is replaced.
 */
class MojoRunner {

    /**
     * Stands in for the forked Maven.
     */
    interface ForkedMaven {
        /**
         * @return the exit code of the build
         */
        int run(InvocationRequest request) throws Exception;
    }

    private static final File FIXTURES = new File(TestUtil.getBasedir(), "src/test/resources/projects");

    private final Path basedir;

    private final MavenProject project = new MavenProject();

    private final Properties userProperties = new Properties();

    private final List<InvocationRequest> invocations = Collections.synchronizedList(new ArrayList<>());

    private final List<String> console = Collections.synchronizedList(new ArrayList<>());

    private ForkedMaven forkedMaven = request -> 0;

    MojoRunner(Path directory) throws IOException {
        basedir = directory.toRealPath();
        project.setGroupId("org.apache.maven.plugins.invoker");
        project.setArtifactId("outer-project");
        project.setVersion("1.0-SNAPSHOT");
        project.setFile(basedir.resolve("pom.xml").toFile());
        project.getBuild().setDirectory(basedir.resolve("target").toString());
        project.getBuild().setOutputDirectory(basedir.resolve("target/classes").toString());
        project.getBuild()
                .setTestOutputDirectory(basedir.resolve("target/test-classes").toString());
        project.getProperties().setProperty("project.build.sourceEncoding", "UTF-8");
    }

    /**
     * @return the project that configures the plugin
     */
    MavenProject getProject() {
        return project;
    }

    /**
     * Copies projects from <code>src/test/resources/projects</code> to <code>src/it</code>.
     */
    MojoRunner withProjects(String fixture) throws IOException {
        FileUtils.copyDirectory(
                new File(FIXTURES, fixture), basedir.resolve("src/it").toFile());
        return this;
    }

    /**
     * Creates <code>src/it/&lt;name&gt;/pom.xml</code>.
     */
    MojoRunner withProject(String name) throws IOException {
        return withFile("src/it/" + name + "/pom.xml", "<project/>");
    }

    MojoRunner withFile(String path, String content) throws IOException {
        Path file = basedir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    MojoRunner withUserProperty(String name, String value) {
        userProperties.setProperty(name, value);
        return this;
    }

    MojoRunner withForkedMaven(ForkedMaven maven) {
        forkedMaven = maven;
        return this;
    }

    /**
     * Executes a goal, each call with a new mojo like a goal of its own in the build.
     *
     * @param configuration the content of the <code>&lt;configuration&gt;</code> element
     */
    void execute(String goal, String configuration) throws Exception {
        console.clear();
        PluginDescriptor plugin = pluginDescriptor();
        MojoDescriptor descriptor = plugin.getMojo(goal);
        MavenSession session = session();
        AbstractMojo mojo = newMojo(goal);
        mojo.setLog(new ConsoleLog());

        PluginParameterExpressionEvaluator evaluator =
                new PluginParameterExpressionEvaluator(session, new MojoExecution(descriptor));
        new BasicComponentConfigurator()
                .configureComponent(
                        mojo,
                        effectiveConfiguration(descriptor, configuration),
                        evaluator,
                        new ClassWorld("test", getClass().getClassLoader()).getClassRealm("test"));

        mojo.execute();
    }

    private PluginDescriptor pluginDescriptor() throws Exception {
        URL resource = getClass().getResource("/META-INF/maven/plugin.xml");
        assertThat(resource)
                .as("plugin descriptor, generated in the process-classes phase")
                .isNotNull();
        try (Reader reader = new InputStreamReader(resource.openStream(), StandardCharsets.UTF_8)) {
            PluginDescriptor plugin = new PluginDescriptorBuilder().build(reader);
            plugin.setArtifacts(Collections.emptyList());
            return plugin;
        }
    }

    private static PlexusConfiguration effectiveConfiguration(MojoDescriptor descriptor, String configuration)
            throws Exception {
        Xpp3Dom dom = Xpp3DomBuilder.build(new StringReader("<configuration>" + configuration + "</configuration>"));
        PlexusConfiguration effective = new XmlPlexusConfiguration(dom);
        PlexusConfiguration defaults = descriptor.getMojoConfiguration();
        for (PlexusConfiguration parameter : effective.getChildren()) {
            assertThat(descriptor.getParameterMap())
                    .as("parameter %s of the goal %s", parameter.getName(), descriptor.getGoal())
                    .containsKey(parameter.getName());
        }
        for (PlexusConfiguration parameter : defaults.getChildren()) {
            if (effective.getChild(parameter.getName(), false) == null) {
                effective.addChild(parameter);
            }
        }
        return effective;
    }

    @SuppressWarnings("deprecation")
    private MavenSession session() {
        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        request.setLocalRepositoryPath(basedir.resolve("local-repo").toFile());
        request.setUserProperties(userProperties);
        MavenSession session = new MavenSession(null, null, request, new DefaultMavenExecutionResult());
        session.setProjects(Collections.singletonList(project));
        return session;
    }

    private AbstractMojo newMojo(String goal) throws Exception {
        Invoker invoker = mock(Invoker.class);
        when(invoker.execute(any())).thenAnswer(call -> fork(call.getArgument(0)));
        InterpolatorUtils interpolatorUtils = new InterpolatorUtils(project);
        switch (goal) {
            case "run":
                return new InvokerMojo(invoker, null, null, interpolatorUtils);
            case "integration-test":
                return new IntegrationTestMojo(invoker, null, null, interpolatorUtils);
            case "verify":
                return new VerifyMojo();
            default:
                throw new IllegalArgumentException(goal);
        }
    }

    private InvocationResult fork(InvocationRequest request) throws Exception {
        invocations.add(request);
        int exitCode = forkedMaven.run(request);
        InvocationResult result = mock(InvocationResult.class);
        when(result.getExitCode()).thenReturn(exitCode);
        return result;
    }

    /**
     * @return the Maven invocations of all executed goals, in their order
     */
    List<InvocationRequest> getInvocations() {
        return invocations;
    }

    /**
     * @return the directory names of the invoked projects, in the order of the invocations
     */
    List<String> getInvokedProjects() {
        return invocations.stream()
                .map(request -> request.getBaseDirectory().getName())
                .collect(Collectors.toList());
    }

    /**
     * @return the lines that the last executed goal wrote to the console
     */
    List<String> getConsole() {
        return console;
    }

    Path path(String path) {
        return basedir.resolve(path);
    }

    String read(String path) throws IOException {
        return new String(Files.readAllBytes(basedir.resolve(path)), StandardCharsets.UTF_8);
    }

    BuildJob report(String name) throws Exception {
        try (Reader reader = Files.newBufferedReader(reports().resolve("BUILD-" + name + ".xml"))) {
            return new BuildJobXpp3Reader().read(reader);
        }
    }

    Xpp3Dom junitReport(String name) throws Exception {
        try (Reader reader = Files.newBufferedReader(reports().resolve("TEST-" + name + ".xml"))) {
            return Xpp3DomBuilder.build(reader);
        }
    }

    private Path reports() {
        return basedir.resolve("target/invoker-reports");
    }

    /**
     * Records the lines the way Maven prints them.
     */
    private class ConsoleLog extends SystemStreamLog {

        @Override
        public void debug(CharSequence content) {
            console.add("[DEBUG] " + content);
        }

        @Override
        public void debug(CharSequence content, Throwable error) {
            debug(content);
        }

        @Override
        public boolean isDebugEnabled() {
            return true;
        }

        @Override
        public void info(CharSequence content) {
            console.add("[INFO] " + content);
        }

        @Override
        public void warn(CharSequence content) {
            console.add("[WARNING] " + content);
        }

        @Override
        public void error(CharSequence content) {
            console.add("[ERROR] " + content);
        }
    }
}
