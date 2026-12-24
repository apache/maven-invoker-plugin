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

def buildLog = new File(basedir, 'build.log').text
assert buildLog.contains('[INFO] BUILD SUCCESS')

// help:system prints the environment of the forked build
def mavenOpts = { String it ->
    def line = new File(basedir, "src/it/${it}/build.log").readLines().find { it.startsWith('MAVEN_OPTS=') }
    assert line != null
    line
}

def defaultOpts = mavenOpts('default')
assert defaultOpts.contains('-XX:TieredStopAtLevel=1 -Dlightweight.marker=mojo')

def ownGcOpts = mavenOpts('own-gc')
assert ownGcOpts.contains('-XX:TieredStopAtLevel=1 -XX:+UseG1GC -Dlightweight.marker=it')

// starts only when the plugin selects no garbage collector of its own
assert mavenOpts('jvm-config-gc').contains('-XX:TieredStopAtLevel=1 -Dlightweight.marker=mojo')

def disabledOpts = mavenOpts('disabled')
assert disabledOpts.contains('-Dlightweight.marker=mojo')
assert !disabledOpts.contains('TieredStopAtLevel')
