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

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.apache.maven.plugins.invoker.model.BuildJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Execute build jobs with parallel.
 *
 * @author Slawomir Jaranowski
 */
class JobExecutor {

    private final Logger logger = LoggerFactory.getLogger(JobExecutor.class);

    interface ThrowableJobConsumer {
        void accept(BuildJob t) throws Throwable;
    }

    private final List<BuildJob> jobs;
    private final int threadsCount;
    private final long shutdownTimeoutMillis;

    JobExecutor(List<BuildJob> jobs, int threadsCount) {
        // an interrupted job only has to end its Maven process and to run its post-build script; the limit is for
        // scripts that ignore the interrupt, the caller then cleans up although they are still running
        this(jobs, threadsCount, TimeUnit.MINUTES.toMillis(1));
    }

    JobExecutor(List<BuildJob> jobs, int threadsCount, long shutdownTimeoutMillis) {
        this.jobs = jobs;
        this.threadsCount = threadsCount;
        this.shutdownTimeoutMillis = shutdownTimeoutMillis;
    }

    public void forEach(ThrowableJobConsumer jobConsumer) {
        // group and sort jobs by ordinal
        Map<Integer, List<BuildJob>> groupedJobs = jobs.stream()
                .sorted(Comparator.comparing(BuildJob::getOrdinal).reversed())
                .collect(Collectors.groupingBy(BuildJob::getOrdinal, LinkedHashMap::new, Collectors.toList()));

        ExecutorService executorService = Executors.newFixedThreadPool(threadsCount);

        groupedJobs.forEach((key, value) -> {
            // prepare list of callable tasks
            List<Callable<Void>> callableJobs = value.stream()
                    .map(buildJob -> (Callable<Void>) () -> {
                        try {
                            jobConsumer.accept(buildJob);
                        } catch (Throwable e) {
                            buildJob.setResult(BuildJob.Result.ERROR);
                            buildJob.setFailureMessage(String.valueOf(e));
                            // should not happen here
                            // it can be an error in process job result on preparing job for executing
                            // after execution job, job reports is already write to file,
                            // so changing job state can be missed
                            logger.error("Error executing job: {}", buildJob, e);
                        }
                        return null;
                    })
                    .collect(Collectors.toList());

            try {
                executorService.invokeAll(callableJobs);
            } catch (InterruptedException e) {
                // the caller must not clean up before the running jobs have ended
                shutdownAndWait(executorService);
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        });

        // all task are finished here
        executorService.shutdownNow();
    }

    private void shutdownAndWait(ExecutorService executorService) {
        // no shutdownNow: invokeAll has already interrupted the jobs, a second time would disturb their cleanup
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(shutdownTimeoutMillis, TimeUnit.MILLISECONDS)) {
                logger.warn("Some jobs are still running after the build was interrupted");
            }
        } catch (InterruptedException e) {
            // stop waiting at once, forEach sets the interrupt flag again
            logger.debug("Interrupted again, not waiting for running jobs", e);
        }
    }
}
