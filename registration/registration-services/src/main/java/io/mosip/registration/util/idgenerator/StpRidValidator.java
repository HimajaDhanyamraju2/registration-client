package io.mosip.registration.util.idgenerator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import io.mosip.kernel.core.idvalidator.exception.InvalidIDException;
import io.mosip.kernel.core.idvalidator.spi.RidValidator;
import io.mosip.kernel.idvalidator.rid.constant.RidExceptionProperty;
import io.mosip.kernel.idvalidator.rid.impl.RidValidatorImpl;

/**
 * Accepts the STP RIDs created by {@link StpRidGenerator}. Any other id goes to
 * the kernel validator, which accepts legacy RIDs and throws
 * {@link InvalidIDException} for invalid ones.
 */
@Component
@Primary
public class StpRidValidator implements RidValidator<String> {

	@Autowired
	private RidValidatorImpl kernelRidValidator;

	@Override
	public boolean validateId(String id) {
		return isStpRid(id) || kernelRidValidator.validateId(id);
	}

	/**
	 * An STP RID does not contain the center id, so only the machine id is checked
	 * for it.
	 */
	@Override
	public boolean validateId(String id, String centerId, String machineId) {
		if (!isStpRid(id)) {
			return kernelRidValidator.validateId(id, centerId, machineId);
		}
		if (!StpRidGenerator.isNumeric(machineId) || !id.startsWith(StpRidGenerator.getPrefix() + machineId)) {
			throw new InvalidIDException(RidExceptionProperty.INVALID_MACHINE_ID.getErrorCode(),
					RidExceptionProperty.INVALID_MACHINE_ID.getErrorMessage());
		}
		return true;
	}

	@Override
	public boolean validateId(String id, String centerId, String machineId, int centerIdLength, int machineIdLength,
			int sequenceLength, int timeStampLength) {
		return kernelRidValidator.validateId(id, centerId, machineId, centerIdLength, machineIdLength, sequenceLength,
				timeStampLength);
	}

	@Override
	public boolean validateId(String id, int centerIdLength, int machineIdLength, int sequenceLength,
			int timeStampLength) {
		return kernelRidValidator.validateId(id, centerIdLength, machineIdLength, sequenceLength, timeStampLength);
	}

	private static boolean isStpRid(String id) {
		return StpRidGenerator.isEnabled() && StpRidGenerator.isNumeric(id)
				&& id.length() == StpRidGenerator.getLength() && id.startsWith(StpRidGenerator.getPrefix());
	}
}
