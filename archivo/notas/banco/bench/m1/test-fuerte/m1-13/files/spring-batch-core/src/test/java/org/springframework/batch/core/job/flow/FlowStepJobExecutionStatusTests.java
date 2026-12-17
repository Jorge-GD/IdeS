/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.springframework.batch.core.job.flow;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.job.builder.FlowBuilder;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.flow.support.SimpleFlow;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JobRepositoryFactoryBean;
import org.springframework.batch.core.step.StepSupport;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.support.JdbcTransactionManager;

/**
 * Verifies that a {@link FlowStep} does not leak the final status of its inner flow into
 * the enclosing {@link JobExecution}: while the job is still running (for example, while
 * a step that follows the {@link FlowStep} executes) the {@link JobExecution} must remain
 * {@link BatchStatus#STARTED}, and only become {@link BatchStatus#COMPLETED} once the
 * whole job has finished.
 */
class FlowStepJobExecutionStatusTests {

	private JobRepository jobRepository;

	@BeforeEach
	void setUp() throws Exception {
		EmbeddedDatabase embeddedDatabase = new EmbeddedDatabaseBuilder()
			.addScript("/org/springframework/batch/core/schema-drop-hsqldb.sql")
			.addScript("/org/springframework/batch/core/schema-hsqldb.sql")
			.build();
		JobRepositoryFactoryBean factory = new JobRepositoryFactoryBean();
		factory.setDataSource(embeddedDatabase);
		factory.setTransactionManager(new JdbcTransactionManager(embeddedDatabase));
		factory.afterPropertiesSet();
		this.jobRepository = factory.getObject();
	}

	@Test
	void jobExecutionStaysStartedWhileStepAfterFlowStepRuns() throws Exception {
		// given a flow step wrapping an inner flow with a single step...
		Flow innerFlow = new FlowBuilder<SimpleFlow>("innerFlow").start(completingStep("innerStep")).end();
		Step flowStep = new StepBuilder("flowStep", this.jobRepository).flow(innerFlow).build();

		// ...followed by an additional step that records the status of the job execution
		// while it is running
		AtomicReference<BatchStatus> statusSeenByAdditionalStep = new AtomicReference<>();
		Step additionalStep = new StepSupport("additionalStep") {
			@Override
			public void execute(StepExecution stepExecution) {
				statusSeenByAdditionalStep.set(stepExecution.getJobExecution().getStatus());
				stepExecution.upgradeStatus(BatchStatus.COMPLETED);
				stepExecution.setExitStatus(ExitStatus.COMPLETED);
				jobRepository.update(stepExecution);
			}
		};

		Job job = new JobBuilder("job", this.jobRepository).start(flowStep).next(additionalStep).build();

		// when
		JobExecution jobExecution = this.jobRepository.createJobExecution("job", new JobParameters());
		job.execute(jobExecution);

		// then the additional step did run, and saw the job still STARTED
		assertEquals(3, jobExecution.getStepExecutions().size());
		assertEquals(BatchStatus.STARTED, statusSeenByAdditionalStep.get(),
				"JobExecution must remain STARTED while the step after the FlowStep is running");

		// and the job ends up COMPLETED
		assertEquals(BatchStatus.COMPLETED, jobExecution.getStatus());
		assertEquals(ExitStatus.COMPLETED.getExitCode(), jobExecution.getExitStatus().getExitCode());
	}

	private Step completingStep(String name) {
		return new StepSupport(name) {
			@Override
			public void execute(StepExecution stepExecution) {
				stepExecution.upgradeStatus(BatchStatus.COMPLETED);
				stepExecution.setExitStatus(ExitStatus.COMPLETED);
				jobRepository.update(stepExecution);
			}
		};
	}

}
