package org.nhindirect.config.autoconfig;

import org.nhindirect.common.crypto.KeyStoreProtectionManager;
import org.nhindirect.common.crypto.impl.BootstrappedKeyStoreProtectionManager;
import org.nhindirect.common.crypto.impl.BootstrappedPKCS11Credential;
import org.nhindirect.common.crypto.impl.StaticCachedPKCS11TokenKeyStoreProtectionManager;
import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import lombok.extern.slf4j.Slf4j;

@AutoConfiguration
@Slf4j
public class KeyStoreAutoConfiguration
{	
	
	  @Value("${direct.config.keystore.keyStorePin:som3randomp!n}")	
	  private String keyStorePin;
	  
	  @Value("${direct.config.keystore.keyStoreType:Luna}")	
	  private String keyStoreType;
	  
	  @Value("${direct.config.keystore.keyStoreSourceAsString:slot:0}")	
	  private String keyStoreSourceAsString;
	  
	  @Value("${direct.config.keystore.keyStoreProviderName:com.safenetinc.luna.provider.LunaProvider}")	
	  private String keyStoreProviderName;
	  
	  @Value("${direct.config.keystore.keyStorePassPhraseAlias:keyStorePassPhrase}")	
	  private String keyStorePassPhraseAlias;
	  
	  @Value("${direct.config.keystore.privateKeyPassPhraseAlias:privateKeyPassPhrase}")	
	  private String privateKeyPassPhraseAlias;

	  @Value("${direct.config.keystore.initOnStart:true}")	
	  private String initOnStart;	  
	  
	  @Value("${direct.config.keystore.keyStorePassPhrase:H1TBr0s!}")	
	  private String keyStorePassPhrase;	  
	  
	  @Value("${direct.config.keystore.privateKeyPassPhrase:H1TCh1ckS!}")	
	  private String privateKeyPassPhrase;	
	  
	  /**
	   * The number of PBE iterations used when the config service protects (wraps) a PKCS12 key store.  BouncyCastle 1.87
	   * raised its default from 51200 to 300000, which makes every PKCS12 wrap/unwrap roughly 5 times slower and can cause 
	   * certificate lookups to time out in downstream clients such as the DNS server.  The default here is the pre 1.87 BouncyCastle
	   * value; it can be raised through configuration if more protection is desired.
	   */
	  @Value("${direct.config.keystore.pkcsWrapIterations:51200}")	
	  private int pkcsWrapIterations;	
	  
	  /**
	   * BouncyCastle system property that controls the PKCS12 iteration count used when a PKCS12 file is written.
	   */
	  static final String BC_PKCS12_STORE_IT_COUNT_PROPERTY = "org.bouncycastle.pkcs12.store_it_count";
	  
	  /**
	   * BouncyCastle accepts store iteration counts in the range of 1 to 2,500,000.  Values outside of this range are
	   * ignored by BouncyCastle and its own default is used instead.
	   */
	  static final int BC_MAX_STORE_IT_COUNT = 2500000;
	  
	  
	  /**
	   * Applies the configured PKCS12 iteration count to BouncyCastle.  BouncyCastle reads this system property each time
	   * it writes a PKCS12 file, so it only needs to be set once after the configuration values have been injected.
	   */
	  @PostConstruct
	  void applyPkcsWrapIterations()
	  {
		  if (pkcsWrapIterations < 1 || pkcsWrapIterations > BC_MAX_STORE_IT_COUNT)
		  {
			  log.warn("direct.config.keystore.pkcsWrapIterations value {} is outside the supported range of 1 to {}.  " +
					  "BouncyCastle will use its own default instead.", pkcsWrapIterations, BC_MAX_STORE_IT_COUNT);
		  }
		  
		  System.setProperty(BC_PKCS12_STORE_IT_COUNT_PROPERTY, Integer.toString(pkcsWrapIterations));
		  log.info("PKCS12 wrap iterations set to {}.", pkcsWrapIterations);
	  }
	  
	  @Bean	  
	  @ConditionalOnProperty(name="direct.config.keystore.hsmpresent", havingValue="true")
	  KeyStoreProtectionManager hsmKeyStoreProtectionManager()
	  {
		  log.info("HSM configured.  Attempting to connect to device.");
		  
		  // Special case for String "null" so the source string can be set to null if needed
		  if (keyStoreSourceAsString.equalsIgnoreCase("null"))
			  keyStoreSourceAsString = null;
		  
		  StringBuilder builder = new StringBuilder("HSM configuration details: \r\n");
		  builder.append("\tkeyStoreType: ").append(keyStoreType).append("\r\n");
		  builder.append("\tkeyStoreSourceAsString: ").append(keyStoreSourceAsString).append("\r\n");
		  builder.append("\tkeyStoreProviderName: ").append(keyStoreProviderName).append("\r\n");
		  builder.append("\tkeyStorePassPhraseAlias: ").append(keyStorePassPhraseAlias).append("\r\n");
		  builder.append("\tinitOnStart: ").append(initOnStart).append("\r\n");
		  
		  log.info(builder.toString());
		  
		  try
		  {
			  final BootstrappedPKCS11Credential cred = new BootstrappedPKCS11Credential(keyStorePin);
			  final StaticCachedPKCS11TokenKeyStoreProtectionManager mgr = new StaticCachedPKCS11TokenKeyStoreProtectionManager();
			  mgr.setCredential(cred);
			  mgr.setKeyStoreType(keyStoreType);
			  mgr.setKeyStoreSourceAsString(keyStoreSourceAsString);
			  mgr.setKeyStoreProviderName(keyStoreProviderName);
			  mgr.setKeyStorePassPhraseAlias(keyStorePassPhraseAlias);
			  mgr.setPrivateKeyPassPhraseAlias(privateKeyPassPhraseAlias);
			  
			  if (Boolean.parseBoolean(initOnStart))
				  mgr.initTokenStore();
			  
			  return mgr;
		  }
		  catch (Exception e)
		  {
			   throw new RuntimeException(e);
		  }
	  }
	  
	  @Bean	  
	  @ConditionalOnProperty(name="direct.config.keystore.bootstrapmanager", havingValue="true")
	  KeyStoreProtectionManager nonHSMKeyStoreProtectionManager()
	  {
		  log.info("No HSM configured.");
		  
		  final BootstrappedKeyStoreProtectionManager mgr = new BootstrappedKeyStoreProtectionManager(keyStorePassPhrase, privateKeyPassPhrase);
		  
		  return mgr;
	  }
}
