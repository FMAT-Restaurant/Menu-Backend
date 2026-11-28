package com.fmatrestaurant.menu;

import java.util.Map;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Injects the public key of {@link TestTokens}, generated when the tests start, in every Spring context of the
 * tests (registered in {@code META-INF/spring.factories}). It takes precedence over the environment, so a
 * {@code MENU_JWT_*} variable of the developer's machine does not change the tests.
 */
public class TestJwtKeyInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

	@Override
	public void initialize(ConfigurableApplicationContext context) {
		context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("testJwtVerification", Map.of(
				"menu.jwt.public-key", TestTokens.publicKeyPem(),
				"menu.jwt.public-key-file", "",
				"menu.jwt.algorithm", "RS256",
				"menu.jwt.issuer", TestTokens.ISSUER,
				"menu.jwt.audience", TestTokens.AUDIENCE,
				"menu.jwt.clock-skew", "60s")));
	}

}
