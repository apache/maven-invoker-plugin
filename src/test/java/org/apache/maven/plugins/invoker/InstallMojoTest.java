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
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.apache.maven.plugins.invoker.TestUtil.setVariableValueToObject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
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

        File bomPom = tempDir.resolve("bom.pom").toFile();
        Files.write(
                bomPom.toPath(),
                ("<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                                + "<modelVersion>4.0.0</modelVersion>"
                                + "<groupId>org.example</groupId><artifactId>fixture-bom</artifactId>"
                                + "<version>1.0</version></project>")
                        .getBytes(StandardCharsets.UTF_8));
        when(repositorySystem.resolveArtifact(eq(repositorySession), any(ArtifactRequest.class)))
                .thenAnswer(invocation -> {
                    ArtifactRequest request = invocation.getArgument(1);
                    ArtifactResult result = new ArtifactResult(request);
                    result.setArtifact(request.getArtifact().setFile(bomPom));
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
        when(projectArtifact.getVersion()).thenReturn("5.0-20261206.123456-1");
        when(projectArtifact.getBaseVersion()).thenReturn("5.0-SNAPSHOT");

        InstallMojo mojo = new InstallMojo(repositorySystem, session, new MavenProject());
        mojo.setLog(mock(Log.class));
        mojo.resolveImportedBoms(
                model,
                new HashMap<>(),
                Collections.<RemoteRepository>emptyList(),
                projectArtifact,
                model.getProperties(),
                new InstallMojo.PomResolutionContext());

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

        Log log = mock(Log.class);
        InstallMojo mojo = new InstallMojo(repositorySystem, session, new MavenProject());
        mojo.setLog(log);
        mojo.resolveImportedBoms(
                model,
                new HashMap<>(),
                Collections.<RemoteRepository>emptyList(),
                new org.eclipse.aether.artifact.DefaultArtifact("org.example", "consumer", "", "pom", "1.0"),
                new Properties(),
                new InstallMojo.PomResolutionContext());

        verifyNoInteractions(repositorySystem);
        verify(log).warn(contains("unresolved-bom:${missing.version}"));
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
