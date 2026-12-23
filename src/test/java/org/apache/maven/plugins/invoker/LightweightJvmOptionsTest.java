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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LightweightJvmOptionsTest {

    private static final String LIGHTWEIGHT = "-XX:TieredStopAtLevel=1 -XX:+UseSerialGC";

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "''|-XX:TieredStopAtLevel=1 -XX:+UseSerialGC",
                "-Xmx512m|-XX:TieredStopAtLevel=1 -XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=4|-XX:+UseSerialGC",
                "-XX:-TieredCompilation|-XX:+UseSerialGC",
                "-XX:+UseG1GC|-XX:TieredStopAtLevel=1",
                "-XX:+UseZGC|-XX:TieredStopAtLevel=1",
                "-XX:-UseSerialGC|-XX:TieredStopAtLevel=1",
                "-XX:+UseGCOverheadLimit|-XX:TieredStopAtLevel=1 -XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=1 -XX:+UseParallelGC|''",
            })
    void addsOnlyTheFlagsMavenOptsDoesNotDecide(String mavenOpts, String expected) {
        assertThat(LightweightJvmOptions.lightweightJvmOptions(mavenOpts)).isEqualTo(expected);
    }

    @Test
    void keepsTheInheritedMavenOptsWhenTheRequestSetsNone() {
        // the forked build inherits MAVEN_OPTS of this process, whatever runs the tests set there
        String inherited = System.getenv("MAVEN_OPTS");
        assumeTrue(inherited == null
                || LightweightJvmOptions.lightweightJvmOptions(inherited).equals(LIGHTWEIGHT));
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

    @Test
    void leavesMavenOptsAloneWhenItDecidesBoth() {
        InvocationRequest request = new DefaultInvocationRequest();
        request.setMavenOpts("-XX:TieredStopAtLevel=4 -XX:+UseG1GC");

        LightweightJvmOptions.addLightweightJvmOptions(request);

        assertThat(request.getMavenOpts()).isEqualTo("-XX:TieredStopAtLevel=4 -XX:+UseG1GC");
        assertThat(request.getShellEnvironments()).doesNotContainKey("MAVEN_OPTS");
    }

    private static void assertMavenOpts(InvocationRequest request, String expected) {
        // the forked build gets the shell environment entry; mavenOpts must tell the same
        assertThat(request.getShellEnvironments()).containsEntry("MAVEN_OPTS", expected);
        assertThat(request.getMavenOpts()).isEqualTo(expected);
    }
}
