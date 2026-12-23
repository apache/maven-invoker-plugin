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

import java.util.Map;
import java.util.regex.Pattern;

import org.apache.maven.shared.invoker.InvocationRequest;

/**
 * Adds the JVM option of a lighter forked JVM, <code>-XX:TieredStopAtLevel=1</code>, to the <code>MAVEN_OPTS</code> of
 * a forked build, see the <code>lightweightForkedJvm</code> parameter of the invoker mojos.
 * <p>
 * No garbage collector is selected here: a JVM that gets two different collectors does not start, and the other one can
 * come from places this class does not see, such as <code>.mvn/jvm.config</code>, <code>JAVA_TOOL_OPTIONS</code> or a
 * Maven build started by the integration test, which inherits <code>MAVEN_OPTS</code>.
 */
final class LightweightJvmOptions {

    /** Options in <code>MAVEN_OPTS</code> that already decide how the JIT tiers. */
    private static final Pattern TIERED_COMPILATION_OPTION =
            Pattern.compile("-XX:(TieredStopAtLevel=|[+-]TieredCompilation\\b)");

    private static final String LIGHTWEIGHT_OPTION = "-XX:TieredStopAtLevel=1";

    private LightweightJvmOptions() {}

    /**
     * Adds the lightweight JVM option to the <code>MAVEN_OPTS</code> the forked build will see, unless it already
     * chooses otherwise. The forked build inherits the <code>MAVEN_OPTS</code> of this process when the request sets
     * none.
     *
     * @param request the invocation request, with its <code>MAVEN_OPTS</code> sources already set
     */
    static void addLightweightJvmOptions(InvocationRequest request) {
        // the same order of precedence as the invoker: a shell environment entry wins over the request's mavenOpts,
        // which wins over the inherited environment; an entry without a value removes MAVEN_OPTS from the forked
        // build, so it counts as set, to an empty value
        Map<String, String> shellEnvironments = request.getShellEnvironments();
        String opts;
        if (shellEnvironments.containsKey("MAVEN_OPTS")) {
            opts = shellEnvironments.get("MAVEN_OPTS");
        } else if (request.getMavenOpts() != null) {
            opts = request.getMavenOpts();
        } else {
            opts = System.getenv("MAVEN_OPTS");
        }
        if (opts == null) {
            opts = "";
        }
        if (TIERED_COMPILATION_OPTION.matcher(opts).find()) {
            return;
        }
        String newOpts = opts.trim().isEmpty() ? LIGHTWEIGHT_OPTION : LIGHTWEIGHT_OPTION + " " + opts;
        // the shell environment entry is what the forked build gets; mavenOpts keeps the request telling the same
        request.addShellEnvironment("MAVEN_OPTS", newOpts);
        request.setMavenOpts(newOpts);
    }
}
