package com.fmatrestaurant.menu.application.exception;

import java.util.UUID;

/** The image belongs to an ARCHIVED entry or to an offer of one, so its file cannot be replaced. */
public class ImageOwnerArchivedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ImageOwnerArchivedException(UUID imageId) {
		super("The image " + imageId + " belongs to an ARCHIVED entry or to one of its offers; its file cannot "
				+ "change");
	}

}
