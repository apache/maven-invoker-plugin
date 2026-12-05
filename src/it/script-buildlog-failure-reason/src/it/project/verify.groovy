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

// the build failed as expected; check that it failed in the compiler and not for another reason
def log = buildLog.getText('UTF-8')
assert log =~ /Failed to execute goal org\.apache\.maven\.plugins:maven-compiler-plugin:[^:]+:compile / : "the build did not fail in compiler:compile"

new File(basedir, "verified.txt").createNewFile()

return true
