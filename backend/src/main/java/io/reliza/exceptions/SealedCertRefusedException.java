/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A sealed secrets certificate was refused for an instance, for the reason {@link #getReason()} names (TPF-350).
 *
 * <p>The caller decides on the reason, never on the message: {@code GraphQLExceptionHandlers} surfaces it as
 * {@code extensions.code = SEALED_CERT_REFUSED} with {@code extensions.reason}. The message is a fixed sentence per
 * reason and never repeats a value the caller sent.
 *
 * <p>Unchecked, so that the transaction of the refused request rolls back: a {@code @Transactional} method commits on
 * the checked {@code RelizaException}.
 */
public class SealedCertRefusedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String ERROR_CODE = "SEALED_CERT_REFUSED";

	public static final String DIFFERENT_CERTIFICATE_STORED_TEXT = "A different sealed-secrets certificate is stored"
			+ " for this instance, and the key of the instance cannot replace it. A user who may change the instance"
			+ " replaces or removes the property SEALED_SECRETS_CERT on the page of the instance.";

	public static final String NOT_A_CERTIFICATE_TEXT = "The text is not a certificate that the sealing can read."
			+ " Give the certificate as kubeseal --fetch-cert prints it, or that text in base64.";

	public enum Reason {
		/** Another certificate is stored for the instance; the instance's or the cluster's key cannot replace it. */
		DIFFERENT_CERTIFICATE_STORED(DIFFERENT_CERTIFICATE_STORED_TEXT),
		/** A new value of the certificate property cannot be read as a certificate. */
		NOT_A_CERTIFICATE(NOT_A_CERTIFICATE_TEXT);

		private final String sentence;

		Reason(String sentence) {
			this.sentence = sentence;
		}

		public String sentence() {
			return sentence;
		}
	}

	private final Reason reason;

	public SealedCertRefusedException(Reason reason) {
		super(reason.sentence());
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
