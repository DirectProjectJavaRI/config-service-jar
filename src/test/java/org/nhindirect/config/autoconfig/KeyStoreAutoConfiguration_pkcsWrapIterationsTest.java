package org.nhindirect.config.autoconfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Security;
import java.security.cert.X509Certificate;
import java.util.Date;

import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.pkcs.ContentInfo;
import org.bouncycastle.asn1.pkcs.Pfx;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.nhindirect.config.model.utils.CertUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Tests that the PKCS12 wrap iteration count is configurable and defaults to the pre BouncyCastle 1.87 value.
 */
public class KeyStoreAutoConfiguration_pkcsWrapIterationsTest
{
	private static final String PROP = KeyStoreAutoConfiguration.BC_PKCS12_STORE_IT_COUNT_PROPERTY;
	
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(KeyStoreAutoConfiguration.class));
	
	private String savedValue;
	
	@BeforeEach
	public void setUp()
	{
		savedValue = System.getProperty(PROP);
		System.clearProperty(PROP);
		if (Security.getProvider("BC") == null)
			Security.addProvider(new BouncyCastleProvider());
	}
	
	@AfterEach
	public void tearDown()
	{
		if (savedValue == null)
			System.clearProperty(PROP);
		else
			System.setProperty(PROP, savedValue);
	}
	
	@Test
	public void testDefaultIsPreBc187Value()
	{
		runner.run(ctx -> assertEquals("51200", System.getProperty(PROP)));
	}
	
	@Test
	public void testConfiguredValueIsApplied()
	{
		runner.withPropertyValues("direct.config.keystore.pkcsWrapIterations=123456")
			.run(ctx -> assertEquals("123456", System.getProperty(PROP)));
	}
	
	@Test
	public void testWrittenPkcs12UsesDefaultIterationCount() throws Exception
	{
		runner.run(ctx -> 
		{
			final byte[] p12 = createPkcs12("secret!");
			final byte[] stripped = CertUtils.changePkcs12Protection(p12, "secret!".toCharArray(), "secret!".toCharArray(), 
					new char[0], new char[0]);
			
			// the MAC iteration count is 2x the store iteration count
			assertEquals(BigInteger.valueOf(102400), macIterations(stripped));
		});
	}
	
	@Test
	public void testWrittenPkcs12UsesConfiguredIterationCount() throws Exception
	{
		runner.withPropertyValues("direct.config.keystore.pkcsWrapIterations=100000").run(ctx -> 
		{
			final byte[] p12 = createPkcs12("secret!");
			final byte[] stripped = CertUtils.changePkcs12Protection(p12, "secret!".toCharArray(), "secret!".toCharArray(), 
					new char[0], new char[0]);
			
			assertEquals(BigInteger.valueOf(200000), macIterations(stripped));
		});
	}
	
	private static BigInteger macIterations(byte[] p12) throws Exception
	{
		try (ASN1InputStream in = new ASN1InputStream(new ByteArrayInputStream(p12)))
		{
			final Pfx pfx = Pfx.getInstance(in.readObject());
			return pfx.getMacData().getIterationCount();
		}
	}
	
	private static byte[] createPkcs12(String pw) throws Exception
	{
		final KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
		gen.initialize(2048);
		final KeyPair kp = gen.generateKeyPair();
		final X500Name name = new X500Name("CN=wrap.iterations.test");
		final Date now = new Date();
		final X509Certificate cert = new JcaX509CertificateConverter().getCertificate(
				new JcaX509v3CertificateBuilder(name, BigInteger.ONE, now, new Date(now.getTime() + 86400000L), name, kp.getPublic())
					.build(new JcaContentSignerBuilder("SHA256withRSA").build(kp.getPrivate())));
		
		final KeyStore ks = KeyStore.getInstance("PKCS12", "BC");
		ks.load(null, null);
		ks.setKeyEntry("k", kp.getPrivate(), pw.toCharArray(), new java.security.cert.Certificate[] {cert});
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		ks.store(out, pw.toCharArray());
		return out.toByteArray();
	}
}
