package org.nhindirect.config.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.nhindirect.common.cert.Thumbprint;
import org.nhindirect.config.PqcTestCerts;
import org.nhindirect.config.PqcTestCerts.TestCert;
import org.nhindirect.config.SpringBaseTest;
import org.nhindirect.config.model.Anchor;
import org.nhindirect.config.model.EntityStatus;

/**
 * Stores and retrieves post-quantum and composite trust anchors through the anchor resource.  RSA is included as a
 * control.  Only signing algorithms apply, as KEM keys cannot sign certificates.
 */
public class AnchorResource_pqcAnchorsTest extends SpringBaseTest
{
	@ParameterizedTest
	@ValueSource(strings = {"RSA",
			"ML-DSA-44", "ML-DSA-65", "ML-DSA-87",
			"MLDSA65-ECDSA-P256-SHA512", "MLDSA65-ECDSA-P384-SHA512", "MLDSA65-Ed25519-SHA512"})
	public void anchor_storedAndRetrievedUnchanged(String alg) throws Exception
	{
		final TestCert ca = PqcTestCerts.ca(alg);

		final Anchor anchor = new Anchor();
		anchor.setOwner(ca.owner);
		anchor.setCertificateData(ca.cert.getEncoded());
		anchor.setStatus(EntityStatus.ENABLED);
		anchor.setIncoming(true);
		anchor.setOutgoing(true);

		assertEquals(201, webClient.put().uri("/anchor").bodyValue(anchor)
				.retrieve().toBodilessEntity().block().getStatusCode().value());

		final List<Anchor> retrieved = webClient.get().uri("/anchor/{owner}?incoming=true&outgoing=true", ca.owner)
				.retrieve().bodyToFlux(Anchor.class).collectList().block();

		assertEquals(1, retrieved.size());
		assertArrayEquals(ca.cert.getEncoded(), retrieved.get(0).getCertificateData());
		assertEquals(Thumbprint.toThumbprint(ca.cert).toString(), retrieved.get(0).getThumbprint());
		assertEquals(ca.cert, retrieved.get(0).getAnchorAsX509Certificate());
		assertTrue(retrieved.get(0).isIncoming() && retrieved.get(0).isOutgoing());
	}
}
