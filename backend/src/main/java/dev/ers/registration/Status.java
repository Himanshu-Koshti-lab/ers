package dev.ers.registration;

/**
 * PENDING: waits for an admin. APPROVED: the access key works. REJECTED: an admin said no. REVOKED: was approved, an
 * admin withdrew it (the key stops working). CANCELLED: the requester withdrew it before a decision.
 */
public enum Status {
	PENDING, APPROVED, REJECTED, REVOKED, CANCELLED
}
