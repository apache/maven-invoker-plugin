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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.maven.shared.invoker.InvocationRequest;

/**
 * Adds the JVM options of a lighter forked JVM, <code>-XX:TieredStopAtLevel=1 -XX:+UseSerialGC</code>, to the
 * <code>MAVEN_OPTS</code> of a forked build, see the <code>lightweightForkedJvm</code> parameter of the invoker mojos.
 */
final class LightweightJvmOptions {

    /** Options in <code>MAVEN_OPTS</code> that already decide how the JIT tiers. */
    private static final Pattern TIERED_COMPILATION_OPTION =
            Pattern.compile("-XX:(TieredStopAtLevel=|[+-]TieredCompilation\\b)");

    /** Options in <code>MAVEN_OPTS</code> that already decide the garbage collector. */
    private static final Pattern GC_OPTION = Pattern.compile("-XX:[+-]Use\\w*GC\\b");

    private LightweightJvmOptions() {}

    /**
     * Adds the lightweight JVM options to the <code>MAVEN_OPTS</code> the forked build will see, unless it already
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
        String lightweightOpts = lightweightJvmOptions(opts);
        if (lightweightOpts.isEmpty()) {
            return;
        }
        String newOpts = opts.trim().isEmpty() ? lightweightOpts : lightweightOpts + " " + opts;
        // the shell environment entry is what the forked build gets; mavenOpts keeps the request telling the same
        request.addShellEnvironment("MAVEN_OPTS", newOpts);
        request.setMavenOpts(newOpts);
    }

    /**
     * Returns the lightweight JVM options that the given <code>MAVEN_OPTS</code> does not decide yet.
     *
     * @param mavenOpts the <code>MAVEN_OPTS</code> to check, never <code>null</code>
     * @return the options to add, separated by a space, or an empty string when there is none
     */
    static String lightweightJvmOptions(String mavenOpts) {
        List<String> options = new ArrayList<>();
        if (!TIERED_COMPILATION_OPTION.matcher(mavenOpts).find()) {
            options.add("-XX:TieredStopAtLevel=1");
        }
        if (!GC_OPTION.matcher(mavenOpts).find()) {
            options.add("-XX:+UseSerialGC");
        }
        return String.join(" ", options);
    }
}
