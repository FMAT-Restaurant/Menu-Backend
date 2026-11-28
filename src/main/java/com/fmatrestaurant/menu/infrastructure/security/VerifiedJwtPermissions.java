package com.fmatrestaurant.menu.infrastructure.security;

import java.security.PublicKey;
import java.text.ParseException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.fmatrestaurant.menu.application.security.CredentialPermissions;
import com.fmatrestaurant.menu.application.security.InvalidCredentialException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.proc.SingleKeyJWSKeySelector;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

/**
 * Reads {@code permissions} from a JWT only after verifying it (BE-12). The Gateway is the main validator; as
 * defense in depth Menu verifies again:
 * <ul>
 * <li>the signature, with the configured public key and only with the configured asymmetric algorithm (an
 * unsigned {@code alg: none} token, an HMAC token or one signed with another key is rejected);</li>
 * <li>{@code exp}, which is required, with a configurable clock skew (also {@code nbf} when present);</li>
 * <li>{@code iss}, which must be exactly the configured issuer;</li>
 * <li>{@code aud}, which must contain the configured identifier of Menu.</li>
 * </ul>
 * Any failure is an {@link InvalidCredentialException}, answered with 401. A verified token is read with the
 * same rules as before (BE-13): no {@code permissions} is an empty list, and one that is not an array of
 * strings is invalid.
 */
public class VerifiedJwtPermissions implements CredentialPermissions {

	private static final String PERMISSIONS = "permissions";

	private final DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();

	public VerifiedJwtPermissions(PublicKey publicKey, JWSAlgorithm algorithm, String issuer, String audience,
			Duration clockSkew) {
		Objects.requireNonNull(publicKey, "publicKey");
		Objects.requireNonNull(algorithm, "algorithm");
		if (issuer == null || issuer.isBlank()) {
			throw new IllegalArgumentException("The issuer of the JWTs is required");
		}
		if (audience == null || audience.isBlank()) {
			throw new IllegalArgumentException("The audience of Menu is required");
		}
		if (clockSkew == null || clockSkew.isNegative()) {
			throw new IllegalArgumentException("The clock skew must be zero or positive");
		}
		// Tokens without typ, or with typ JWT or at+jwt (RFC 9068), are accepted.
		processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(JOSEObjectType.JWT,
				new JOSEObjectType("at+jwt"), null));
		processor.setJWSKeySelector(new SingleKeyJWSKeySelector<>(algorithm, publicKey));
		DefaultJWTClaimsVerifier<SecurityContext> claims = new DefaultJWTClaimsVerifier<>(Set.of(audience),
				new JWTClaimsSet.Builder().issuer(issuer).build(), Set.of("exp"), null);
		claims.setMaxClockSkew(Math.toIntExact(clockSkew.toSeconds()));
		processor.setJWTClaimsSetVerifier(claims);
	}

	@Override
	public Set<String> permissionsOf(String bearerToken) {
		JWTClaimsSet claims;
		try {
			claims = processor.process(bearerToken, null);
		} catch (ParseException e) {
			throw new InvalidCredentialException("The credential is not a JWT");
		} catch (BadJOSEException | JOSEException e) {
			throw new InvalidCredentialException("The JWT was rejected: " + e.getMessage());
		}
		return permissions(claims.getClaim(PERMISSIONS));
	}

	private static Set<String> permissions(Object claim) {
		if (claim == null) {
			return Set.of();
		}
		if (!(claim instanceof List<?> list)) {
			throw new InvalidCredentialException("The permissions claim must be an array of strings");
		}
		Set<String> granted = new LinkedHashSet<>();
		for (Object permission : list) {
			if (!(permission instanceof String value)) {
				throw new InvalidCredentialException("The permissions claim must be an array of strings");
			}
			granted.add(value);
		}
		return Set.copyOf(granted);
	}

}
