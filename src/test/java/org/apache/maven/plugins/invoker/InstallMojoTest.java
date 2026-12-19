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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.util.artifact.ArtifactIdUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InstallMojoTest {

    @TempDir
    Path tempDir;

    @Test
    void skipInstallationDoesNotCreateTheStagingRepository() throws Exception {
        File itRepo = tempDir.resolve("target/it-repo").toFile();
        // no project, session or repository system: a skipped installation must not touch any of them
        InstallMojo mojo = new InstallMojo(null, null, null);
        setVariableValueToObject(mojo, "localRepositoryPath", itRepo);
        setVariableValueToObject(mojo, "skipInstallation", true);

        mojo.execute();

        assertThat(itRepo).doesNotExist();
    }

    @Test
    void resolvesImportedBomCoordinatesFromParentAndSessionProperties() throws Exception {
        RepositorySystem repositorySystem = mock(RepositorySystem.class);
        RepositorySystemSession repositorySession = mock(RepositorySystemSession.class);
        MavenSession session = mock(MavenSession.class);
        Properties systemProperties = new Properties();
        systemProperties.setProperty("systemBomVersion", "3.0");
        Properties userProperties = new Properties();
        userProperties.setProperty("revision", "2.0");
        when(session.getRepositorySession()).thenReturn(repositorySession);
        when(session.getSystemProperties()).thenReturn(systemProperties);
        when(session.getUserProperties()).thenReturn(userProperties);

        Path bomPom = tempDir.resolve("bom.pom");
        Files.write(
                bomPom,
                ("<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                                + "<modelVersion>4.0.0</modelVersion>"
                                + "<groupId>org.example</groupId><artifactId>fixture-bom</artifactId>"
                                + "<version>1.0</version></project>")
                        .getBytes(StandardCharsets.UTF_8));
        when(repositorySystem.resolveArtifact(eq(repositorySession), any(ArtifactRequest.class)))
                .thenAnswer(invocation -> {
                    ArtifactRequest request = invocation.getArgument(1);
                    ArtifactResult result = new ArtifactResult(request);
                    result.setArtifact(request.getArtifact().setFile(bomPom.toFile()));
                    return result;
                });

        Model model = new Model();
        Parent parent = new Parent();
        parent.setGroupId("org.example.parent");
        parent.setArtifactId("fixture-parent");
        parent.setVersion("4.5");
        model.setParent(parent);
        model.getProperties().setProperty("revision", "1.0");
        DependencyManagement dependencyManagement = new DependencyManagement();
        dependencyManagement.addDependency(
                importedBom("${project.parent.groupId}", "parent-version-bom", "${project.parent.version}"));
        dependencyManagement.addDependency(importedBom("org.example", "user-property-bom", "${revision}"));
        dependencyManagement.addDependency(importedBom("org.example", "system-property-bom", "${systemBomVersion}"));
        dependencyManagement.addDependency(importedBom("org.example", "project-version-bom", "${project.version}"));
        model.setDependencyManagement(dependencyManagement);

        Artifact projectArtifact = mock(Artifact.class);
        when(projectArtifact.getGroupId()).thenReturn("org.example");
        when(projectArtifact.getArtifactId()).thenReturn("consumer");
        when(projectArtifact.getExtension()).thenReturn("pom");
        when(projectArtifact.getClassifier()).thenReturn("");
        when(projectArtifact.getVersion()).thenReturn("5.0-20261206.123456-1");
        when(projectArtifact.getBaseVersion()).thenReturn("5.0-SNAPSHOT");

        InstallMojo mojo = new InstallMojo(repositorySystem, session, new MavenProject());
        mojo.setLog(mock(Log.class));
        Map<String, Artifact> resolvedArtifacts = new HashMap<>();
        InstallMojo.PomResolutionContext pomResolution = new InstallMojo.PomResolutionContext();
        pomResolution.markProjectPom(projectArtifact);
        mojo.resolveImportedBoms(
                model,
                resolvedArtifacts,
                Collections.<RemoteRepository>emptyList(),
                projectArtifact,
                model.getProperties(),
                pomResolution);

        org.mockito.ArgumentCaptor<ArtifactRequest> requests =
                org.mockito.ArgumentCaptor.forClass(ArtifactRequest.class);
        verify(repositorySystem, times(4)).resolveArtifact(eq(repositorySession), requests.capture());
        List<String> coordinates = requests.getAllValues().stream()
                .map(ArtifactRequest::getArtifact)
                .map(artifact -> artifact.getGroupId() + ":" + artifact.getArtifactId() + ":" + artifact.getVersion())
                .collect(Collectors.toList());
        assertThat(coordinates)
                .containsExactly(
                        "org.example.parent:parent-version-bom:4.5",
                        "org.example:user-property-bom:2.0",
                        "org.example:system-property-bom:3.0",
                        "org.example:project-version-bom:5.0-SNAPSHOT");
        assertThat(resolvedArtifacts.keySet())
                .containsExactlyInAnyOrder(
                        ArtifactIdUtils.toId(
                                new DefaultArtifact("org.example.parent", "parent-version-bom", "", "pom", "4.5")),
                        ArtifactIdUtils.toId(new DefaultArtifact("org.example", "user-property-bom", "", "pom", "2.0")),
                        ArtifactIdUtils.toId(
                                new DefaultArtifact("org.example", "system-property-bom", "", "pom", "3.0")),
                        ArtifactIdUtils.toId(
                                new DefaultArtifact("org.example", "project-version-bom", "", "pom", "5.0-SNAPSHOT")));
    }

    @Test
    void resolvesInheritedAndNestedBomImportsUsingDescendantProperties() throws Exception {
        RepositorySystem repositorySystem = mock(RepositorySystem.class);
        RepositorySystemSession repositorySession = mock(RepositorySystemSession.class);
        MavenSession session = mock(MavenSession.class);
        Properties systemProperties = new Properties();
        systemProperties.setProperty("revision", "88.0");
        Properties userProperties = new Properties();
        userProperties.setProperty("revision", "99.0");
        when(session.getRepositorySession()).thenReturn(repositorySession);
        when(session.getSystemProperties()).thenReturn(systemProperties);
        when(session.getUserProperties()).thenReturn(userProperties);

        Map<String, Path> poms = new HashMap<>();
        poms.put(
                "child-bom",
                writePom(
                        "child-bom.pom",
                        "<parent>"
                                + "<groupId>org.example</groupId><artifactId>parent-bom</artifactId>"
                                + "<version>${revision}</version><relativePath/></parent>"
                                + "<groupId>org.example</groupId><artifactId>child-bom</artifactId><version>1.0</version>"
                                + "<properties><revision>2.0</revision></properties>"
                                + "<dependencyManagement><dependencies>"
                                + "<dependency><groupId>org.example</groupId><artifactId>child-import</artifactId>"
                                + "<version>3.0</version><type>pom</type><scope>import</scope></dependency>"
                                + "</dependencies></dependencyManagement>"));
        poms.put(
                "parent-bom",
                writePom(
                        "parent-bom.pom",
                        "<groupId>org.example</groupId>"
                                + "<artifactId>parent-bom</artifactId><version>2.0</version>"
                                + "<dependencyManagement><dependencies>"
                                + "<dependency><groupId>org.example</groupId><artifactId>parent-import</artifactId>"
                                + "<version>${revision}</version><type>pom</type><scope>import</scope></dependency>"
                                + "</dependencies></dependencyManagement>"));
        poms.put(
                "child-import",
                writePom(
                        "child-import.pom",
                        "<groupId>org.example</groupId>"
                                + "<artifactId>child-import</artifactId><version>3.0</version>"));
        poms.put(
                "parent-import",
                writePom(
                        "parent-import.pom",
                        "<groupId>org.example</groupId>"
                                + "<artifactId>parent-import</artifactId><version>2.0</version>"));
        when(repositorySystem.resolveArtifact(eq(repositorySession), any(ArtifactRequest.class)))
                .thenAnswer(invocation -> {
                    ArtifactRequest request = invocation.getArgument(1);
                    Artifact artifact = request.getArtifact();
                    Path pom = poms.get(artifact.getArtifactId());
                    assertThat(pom).as("fixture for %s", artifact).isNotNull();
                    ArtifactResult result = new ArtifactResult(request);
                    result.setArtifact(artifact.setFile(pom.toFile()));
                    return result;
                });

        Model model = new Model();
        model.getProperties().setProperty("revision", "1.0");
        DependencyManagement dependencyManagement = new DependencyManagement();
        dependencyManagement.addDependency(importedBom("org.example", "child-bom", "1.0"));
        model.setDependencyManagement(dependencyManagement);

        Map<String, Artifact> resolvedArtifacts = new HashMap<>();
        InstallMojo mojo = new InstallMojo(repositorySystem, session, new MavenProject());
        mojo.setLog(mock(Log.class));
        mojo.resolveImportedBoms(
                model,
                resolvedArtifacts,
                Collections.<RemoteRepository>emptyList(),
                new DefaultArtifact("org.example", "consumer", "", "pom", "1.0"),
                model.getProperties(),
                new InstallMojo.PomResolutionContext());

        assertThat(resolvedArtifacts.keySet())
                .containsExactlyInAnyOrder(
                        ArtifactIdUtils.toId(new DefaultArtifact("org.example", "child-bom", "", "pom", "1.0")),
                        ArtifactIdUtils.toId(new DefaultArtifact("org.example", "parent-bom", "", "pom", "2.0")),
                        ArtifactIdUtils.toId(new DefaultArtifact("org.example", "child-import", "", "pom", "3.0")),
                        ArtifactIdUtils.toId(new DefaultArtifact("org.example", "parent-import", "", "pom", "2.0")));
    }

    @Test
    void skipsImportedBomWithUnresolvedVersion() throws Exception {
        RepositorySystem repositorySystem = mock(RepositorySystem.class);
        MavenSession session = mock(MavenSession.class);
        when(session.getSystemProperties()).thenReturn(new Properties());
        when(session.getUserProperties()).thenReturn(new Properties());

        Model model = new Model();
        DependencyManagement dependencyManagement = new DependencyManagement();
        dependencyManagement.addDependency(importedBom("org.example", "unresolved-bom", "${missing.version}"));
        model.setDependencyManagement(dependencyManagement);

        InstallMojo mojo = new InstallMojo(repositorySystem, session, new MavenProject());
        mojo.setLog(mock(Log.class));
        Map<String, Artifact> resolvedArtifacts = new HashMap<>();
        mojo.resolveImportedBoms(
                model,
                resolvedArtifacts,
                Collections.<RemoteRepository>emptyList(),
                new org.eclipse.aether.artifact.DefaultArtifact("org.example", "consumer", "", "pom", "1.0"),
                new Properties(),
                new InstallMojo.PomResolutionContext());

        verifyNoInteractions(repositorySystem);
        assertThat(resolvedArtifacts).isEmpty();
    }

    private Path writePom(String fileName, String model) throws Exception {
        Path path = tempDir.resolve(fileName);
        Files.write(
                path,
                ("<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
                                + model
                                + "</project>")
                        .getBytes(StandardCharsets.UTF_8));
        return path;
    }

    private static Dependency importedBom(String groupId, String artifactId, String version) {
        Dependency dependency = new Dependency();
        dependency.setGroupId(groupId);
        dependency.setArtifactId(artifactId);
        dependency.setVersion(version);
        dependency.setType("pom");
        dependency.setScope("import");
        return dependency;
    }
}
