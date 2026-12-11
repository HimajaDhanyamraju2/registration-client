package io.mosip.registration.util.idgenerator;

/**
 * Error codes raised while generating or validating STP registration ids.
 */
public enum StpRidErrorCode {

	INVALID_CONFIG("REG-STP-RID-001", "Invalid STP RID configuration"),
	INVALID_MACHINE_ID("REG-STP-RID-002", "Invalid machine id for STP RID generation"),
	SEQUENCE_EXHAUSTED("REG-STP-RID-003", "STP RID sequence is exhausted for this machine"),
	SEQUENCE_UPDATE_FAILED("REG-STP-RID-004", "Failed to update the RID sequence");

	private final String errorCode;
	private final String errorMessage;

	StpRidErrorCode(String errorCode, String errorMessage) {
		this.errorCode = errorCode;
		this.errorMessage = errorMessage;
	}

	public String getErrorCode() {
		return errorCode;
	}

	public String getErrorMessage() {
		return errorMessage;
	}
}
