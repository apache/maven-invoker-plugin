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

import org.apache.maven.shared.invoker.DefaultInvocationRequest;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LightweightJvmOptionsTest {

    private static final String LIGHTWEIGHT = "-XX:TieredStopAtLevel=1";

    @ParameterizedTest
    @ValueSource(strings = {"-Xmx512m", "-XX:+UseG1GC", "-XX:+UseParallelGC"})
    void addsOnlyTheJitOption(String mavenOpts) {
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts(mavenOpts);

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertMavenOpts(request, LIGHTWEIGHT + " " + mavenOpts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-XX:TieredStopAtLevel=4", "-XX:-TieredCompilation", "-Xmx512m -XX:+TieredCompilation"})
    void leavesMavenOptsAloneWhenItDecidesTheJitTiers(String mavenOpts) {
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts(mavenOpts);

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertThat(request.getMavenOpts()).isEqualTo(mavenOpts);
        assertThat(request.getShellEnvironments()).doesNotContainKey("MAVEN_OPTS");
    }

    @Test
    void keepsTheInheritedMavenOptsWhenTheRequestSetsNone() {
        // the forked build inherits MAVEN_OPTS of this process, whatever runs the tests set there
        String inherited = System.getenv("MAVEN_OPTS");
        assumeTrue(inherited == null || !inherited.contains("Tiered"));
        InvocationRequest request = new DefaultInvocationRequest();

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertMavenOpts(
                request, inherited == null || inherited.trim().isEmpty() ? LIGHTWEIGHT : LIGHTWEIGHT + " " + inherited);
    }

    @Test
    void prependsToTheRequestMavenOpts() {
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts("-Djava.io.tmpdir=target");

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertMavenOpts(request, LIGHTWEIGHT + " -Djava.io.tmpdir=target");
    }

    @Test
    void usesTheShellEnvironmentOverTheRequestMavenOpts() {
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts("-Djava.io.tmpdir=target");
        request.addShellEnvironment("MAVEN_OPTS", "-XX:+UseG1GC");

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertMavenOpts(request, "-XX:TieredStopAtLevel=1 -XX:+UseG1GC");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void addsTheOptionsWhenTheShellEnvironmentClearsMavenOpts(String value) {
        // an entry without a value removes MAVEN_OPTS from the forked build
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts("-Djava.io.tmpdir=target");
        request.addShellEnvironment("MAVEN_OPTS", value);

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertMavenOpts(request, LIGHTWEIGHT);
    }

    private static void assertMavenOpts(InvocationRequest request, String expected) {
        // the forked build gets the shell environment entry; mavenOpts must tell the same
        assertThat(request.getShellEnvironments()).containsEntry("MAVEN_OPTS", expected);
        assertThat(request.getMavenOpts()).isEqualTo(expected);
    }
}
