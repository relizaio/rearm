/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.service.ComponentReadFilter;
import io.reliza.service.GetComponentService;

/**
 * The transactions the three reads of release references start (TPF-312, round 2 of the mutation hop, item T-1 of the
 * mutant tester): a spy on the transaction manager records the definition of each transaction that starts in the
 * service, and each of the three reads must start a read-only one.
 */
class ReleaseReferenceReadTransactionTest extends ReleaseReferenceReadTestBase {

	@MockitoSpyBean private PlatformTransactionManager transactions;
	@Autowired private GetComponentService components;

	private final List<String> started = new ArrayList<>();

	@Test
	void theThreeReadsStartAReadOnlyTransactionEach() throws Exception {
		World w = world();
		pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		ComponentData product = components.getComponentData(w.p()).orElseThrow();
		doAnswer(i -> {
			TransactionDefinition definition = i.getArgument(0);
			String name = null == definition ? null : definition.getName();
			if (null != name && name.contains("ReleaseReferenceService.")) {
				started.add(name.substring(name.lastIndexOf('.') + 1) + "=" + (definition.isReadOnly() ? "readOnly" : "readWrite"));
			}
			return i.callRealMethod();
		}).when(transactions).getTransaction(any());

		releaseReferenceService.ofSource(w.org(), w.d1(), null, w.d(), ReleaseReferenceStatus.ACTIVE, ComponentReadFilter.all());
		releaseReferenceService.toRelease(w.org(), w.p100(), "1.0.0", product, ReleaseReferenceType.DESCRIBES,
				ComponentReadFilter.all());
		releaseReferenceService.toComponent(w.org(), w.p(), ReleaseReferenceType.DESCRIBES, 10, 0, ComponentReadFilter.all());

		assertEquals(List.of("ofSource=readOnly", "toRelease=readOnly", "toComponent=readOnly"), started);
	}
}
