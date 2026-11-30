package com.fmatrestaurant.menu.application.exception;

import java.util.UUID;

/** The image file was replaced since the version the client read. */
public class StaleImageException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public StaleImageException(UUID id) {
		super("The image " + id + " has changed since it was read");
	}

}
