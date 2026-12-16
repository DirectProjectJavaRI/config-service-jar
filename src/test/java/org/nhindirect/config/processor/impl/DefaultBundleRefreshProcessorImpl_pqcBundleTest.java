package org.nhindirect.config.processor.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.nio.file.Files;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.nhindirect.config.PqcTestCerts;
import org.nhindirect.config.PqcTestCerts.TestCert;
import org.nhindirect.config.SpringBaseTest;
import org.nhindirect.config.store.BundleRefreshError;
import org.nhindirect.config.store.TrustBundle;

/**
 * Refreshes trust bundles of post-quantum and composite anchors, unsigned and signed, through the bundle refresh
 * processor and the data store.  RSA is included as a control.
 */
public class DefaultBundleRefreshProcessorImpl_pqcBundleTest extends SpringBaseTest
{
	@TempDir
	File tempDir;

	private static Stream<String> signingAlgorithms()
	{
		return Stream.of("RSA", "ML-DSA-44", "ML-DSA-65", "ML-DSA-87",
				"MLDSA65-ECDSA-P256-SHA512", "MLDSA65-ECDSA-P384-SHA512", "MLDSA65-Ed25519-SHA512");
	}

	@ParameterizedTest
	@MethodSource("signingAlgorithms")
	public void unsignedBundle_anchorsStored(String alg) throws Exception
	{
		final List<X509Certificate> anchors = anchors(alg);

		final TrustBundle bundle = refresh(certsOnly(anchors), null);

		assertEquals(BundleRefreshError.SUCCESS.ordinal(), bundle.getLastRefreshError());
		assertStored(bundle, anchors);
	}

	@ParameterizedTest
	@MethodSource("signingAlgorithms")
	public void signedBundle_signatureVerified_anchorsStored(String alg) throws Exception
	{
		final List<X509Certificate> anchors = anchors(alg);
		final TestCert signer = PqcTestCerts.ca(alg);

		final TrustBundle bundle = refresh(sign(certsOnly(anchors), signer, alg), signer.cert);

		assertEquals(BundleRefreshError.SUCCESS.ordinal(), bundle.getLastRefreshError());
		assertStored(bundle, anchors);
	}

	@ParameterizedTest
	@MethodSource("signingAlgorithms")
	public void signedBundle_wrongSigningCert_rejected(String alg) throws Exception
	{
		final TrustBundle bundle = refresh(sign(certsOnly(anchors(alg)), PqcTestCerts.ca(alg), alg),
				PqcTestCerts.ca(alg).cert);

		assertEquals(BundleRefreshError.UNMATCHED_SIGNATURE.ordinal(), bundle.getLastRefreshError());
		assertStored(bundle, new ArrayList<X509Certificate>());
	}

	// two anchors of the algorithm under test plus an RSA anchor, as in a community in transition
	private static List<X509Certificate> anchors(String alg) throws Exception
	{
		final List<X509Certificate> retVal = new ArrayList<X509Certificate>();
		retVal.add(PqcTestCerts.ca(alg).cert);
		retVal.add(PqcTestCerts.ca(alg).cert);
		retVal.add(PqcTestCerts.ca("RSA").cert);
		return retVal;
	}

	private static byte[] certsOnly(List<X509Certificate> certs) throws Exception
	{
		final CMSSignedDataGenerator generator = new CMSSignedDataGenerator();
		generator.addCertificates(new JcaCertStore(certs));
		return generator.generate(new CMSProcessableByteArray(new byte[0])).getEncoded();
	}

	private static byte[] sign(byte[] content, TestCert signer, String alg) throws Exception
	{
		final CMSSignedDataGenerator generator = new CMSSignedDataGenerator();
		generator.addSignerInfoGenerator(new JcaSignerInfoGeneratorBuilder(new JcaDigestCalculatorProviderBuilder()
				.setProvider("BC").build()).build(new JcaContentSignerBuilder(alg.equals("RSA") ? "SHA256withRSA" : alg)
				.setProvider("BC").build(signer.keyPair.getPrivate()), signer.cert));

		final CMSSignedData signed = generator.generate(new CMSProcessableByteArray(content), true);
		return signed.getEncoded();
	}

	private TrustBundle refresh(byte[] rawBundle, X509Certificate signingCert) throws Exception
	{
		final File file = new File(tempDir, "bundle.p7b");
		Files.write(file.toPath(), rawBundle);

		TrustBundle bundle = new TrustBundle();
		bundle.setBundleName("PQC Bundle");
		bundle.setBundleURL(file.toURI().toString());
		if (signingCert != null)
			bundle.setSigningCertificateData(signingCert.getEncoded());
		bundle = bundleRepo.save(bundle).block();

		final DefaultBundleRefreshProcessorImpl processor = new DefaultBundleRefreshProcessorImpl();
		processor.setRepositories(bundleRepo, bundleAnchorRepo);
		processor.refreshBundle(bundle).block();

		final TrustBundle retVal = bundleRepo.findById(bundle.getId()).block();
		assertNotNull(retVal);
		return retVal;
	}

	private void assertStored(TrustBundle bundle, List<X509Certificate> expected) throws Exception
	{
		final Set<X509Certificate> stored = bundleAnchorRepo.findByTrustBundleId(bundle.getId()).map(anchor ->
		{
			try
			{
				return (X509Certificate)CertificateFactory.getInstance("X.509")
						.generateCertificate(new java.io.ByteArrayInputStream(anchor.getAnchorData()));
			}
			catch (Exception e)
			{
				throw new IllegalStateException(e);
			}
		}).collect(Collectors.toSet()).block();

		assertEquals(expected.stream().map(c -> c.getSubjectX500Principal().getName()).collect(Collectors.toSet()),
				stored.stream().map(c -> c.getSubjectX500Principal().getName()).collect(Collectors.toSet()));
		assertEquals(expected.size(), stored.size());
	}
}
