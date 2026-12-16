package org.nhindirect.config.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.Key;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.nhindirect.common.cert.Thumbprint;
import org.nhindirect.common.crypto.KeyStoreProtectionManager;
import org.nhindirect.common.crypto.impl.BootstrappedKeyStoreProtectionManager;
import org.nhindirect.config.PqcTestCerts;
import org.nhindirect.config.PqcTestCerts.TestCert;
import org.nhindirect.config.SpringBaseTest;
import org.nhindirect.config.model.Certificate;
import org.nhindirect.config.model.utils.CertUtils;
import org.nhindirect.config.model.utils.CertUtils.CertContainer;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Stores and retrieves post-quantum and composite certificates, with and without private keys, through the certificate
 * resource.  RSA is included as a control.
 */
public class CertificateResource_pqcCertificatesTest extends SpringBaseTest
{
	private static Stream<String> algorithms()
	{
		return Stream.of("RSA",
				"ML-DSA-44", "ML-DSA-65", "ML-DSA-87",
				"MLDSA65-ECDSA-P256-SHA512", "MLDSA65-ECDSA-P384-SHA512", "MLDSA65-Ed25519-SHA512",
				"ML-KEM-512", "ML-KEM-768", "ML-KEM-1024",
				"MLKEM768-X25519-SHA3-256", "MLKEM768-ECDH-P256-SHA3-256", "MLKEM768-ECDH-P384-SHA3-256");
	}

	@Autowired
	protected CertificateResource certService;

	@AfterEach
	public void restoreKeyStoreProtectionMgr()
	{
		certService.setKeyStoreProtectionMgr(keyMgr);
	}

	@ParameterizedTest
	@MethodSource("algorithms")
	public void publicCertificate_storedAndRetrievedUnchanged(String alg) throws Exception
	{
		final TestCert testCert = PqcTestCerts.leaf(alg);

		add(testCert.cert.getEncoded());
		final Certificate retrieved = get(testCert);

		assertArrayEquals(testCert.cert.getEncoded(), retrieved.getData());
		assertEquals(testCert.owner, retrieved.getOwner());
		assertFalse(retrieved.isPrivateKey());
		assertEquals(testCert.cert.getNotBefore().getTime(), retrieved.getValidStartDate().getTimeInMillis());
		assertEquals(testCert.cert.getNotAfter().getTime(), retrieved.getValidEndDate().getTimeInMillis());
		assertEquals(testCert.cert, CertUtils.toX509Certificate(retrieved.getData()));

		final List<Certificate> byOwner = webClient.get().uri("/certificate/{owner}", testCert.owner)
				.retrieve().bodyToFlux(Certificate.class).collectList().block();
		assertEquals(1, byOwner.size());
		assertArrayEquals(testCert.cert.getEncoded(), byOwner.get(0).getData());
	}

	@ParameterizedTest
	@MethodSource("algorithms")
	public void pkcs12WithPrivateKey_storedAndRetrievedWithKey(String alg) throws Exception
	{
		final TestCert testCert = PqcTestCerts.leaf(alg);

		add(testCert.toPkcs12());

		assertPrivateKeyRetrieved(testCert, get(testCert));
	}

	@ParameterizedTest
	@MethodSource("algorithms")
	public void pkcs12WithKeyStoreProtection_protectedAtRestAndStrippedOnRetrieval(String alg) throws Exception
	{
		// one pass phrase for both the key store and private key protection
		final KeyStoreProtectionManager protection = mock(KeyStoreProtectionManager.class);
		final SecretKeySpec key = new SecretKeySpec("unitTestPassPhrase".getBytes(), "AES");
		when(protection.getKeyStoreProtectionKey()).thenReturn(key);
		when(protection.getPrivateKeyProtectionKey()).thenReturn(key);
		certService.setKeyStoreProtectionMgr(protection);

		final TestCert testCert = PqcTestCerts.leaf(alg);
		final byte[] p12 = testCert.toPkcs12();

		add(p12);

		final byte[] atRest = certRepo.findAll().blockFirst().getData();
		assertFalse(Arrays.equals(p12, atRest));
		assertNotNull(CertUtils.changePkcs12Protection(atRest, "unitTestPassPhrase".toCharArray(),
				"unitTestPassPhrase".toCharArray(), "".toCharArray(), "".toCharArray()));

		assertPrivateKeyRetrieved(testCert, get(testCert));
	}

	@ParameterizedTest
	@MethodSource("algorithms")
	public void wrappedPrivateKeyFormat_storedAndRetrievedUnchanged(String alg) throws Exception
	{
		final TestCert testCert = PqcTestCerts.leaf(alg);

		final BootstrappedKeyStoreProtectionManager wrapper =
				new BootstrappedKeyStoreProtectionManager("thirtyTwoBytePassPhraseForAes256", "thirtyTwoBytePassPhraseForAes256");
		final byte[] wrappedKey = wrapper.wrapWithSecretKey((SecretKey)wrapper.getPrivateKeyProtectionKey(),
				testCert.keyPair.getPrivate());
		final byte[] data = CertUtils.certAndWrappedKeyToRawByteFormat(wrappedKey, testCert.cert);

		add(data);
		final Certificate retrieved = get(testCert);

		assertArrayEquals(data, retrieved.getData());
		assertTrue(retrieved.isPrivateKey());

		final CertContainer container = CertUtils.toCertContainer(retrieved.getData());
		assertEquals(testCert.cert, container.getCert());
		assertArrayEquals(wrappedKey, container.getWrappedKeyData());

		// what comes back can still be unwrapped, as the gateway does, by the public key algorithm
		final Key unwrapped = wrapper.unwrapWithSecretKey((SecretKey)wrapper.getPrivateKeyProtectionKey(),
				container.getWrappedKeyData(), container.getCert().getPublicKey().getAlgorithm(), Cipher.PRIVATE_KEY);
		assertArrayEquals(testCert.keyPair.getPrivate().getEncoded(), unwrapped.getEncoded());
	}

	private void add(byte[] data) throws Exception
	{
		final Certificate cert = new Certificate();
		cert.setData(data);

		assertEquals(201, webClient.put().uri("/certificate").bodyValue(cert)
				.retrieve().toBodilessEntity().block().getStatusCode().value());
	}

	private Certificate get(TestCert testCert) throws Exception
	{
		final Certificate retVal = webClient.get()
				.uri("/certificate/{owner}/{thumbprint}", testCert.owner, Thumbprint.toThumbprint(testCert.cert).toString())
				.retrieve().bodyToMono(Certificate.class).block();
		assertNotNull(retVal, "certificate not found by owner and thumbprint");

		return retVal;
	}

	private void assertPrivateKeyRetrieved(TestCert testCert, Certificate retrieved) throws Exception
	{
		assertTrue(retrieved.isPrivateKey());

		final CertContainer container = CertUtils.toCertContainer(retrieved.getData());
		assertEquals(testCert.cert, container.getCert());
		assertNotNull(container.getKey(), "private key missing");
		assertArrayEquals(testCert.keyPair.getPrivate().getEncoded(), container.getKey().getEncoded());
	}
}
