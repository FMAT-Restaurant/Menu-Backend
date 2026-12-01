package com.fmatrestaurant.menu.application.exception;

import java.util.UUID;

/** The image already belongs to an entry or an offer (RF-IMG-04.CA1). */
public class ImageAlreadyAssociatedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ImageAlreadyAssociatedException(UUID imageId) {
		super("The image " + imageId + " is already associated with another resource");
	}

}
