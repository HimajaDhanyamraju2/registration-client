package io.mosip.registration.util.idgenerator;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import io.mosip.kernel.core.dataaccess.exception.DataAccessLayerException;
import io.mosip.kernel.core.idgenerator.spi.RidGenerator;
import io.mosip.kernel.core.logger.spi.Logger;
import io.mosip.kernel.idgenerator.rid.entity.Rid;
import io.mosip.kernel.idgenerator.rid.impl.RidGeneratorImpl;
import io.mosip.kernel.idgenerator.rid.repository.RidRepository;
import io.mosip.registration.config.AppConfig;
import io.mosip.registration.context.ApplicationContext;
import io.mosip.registration.exception.RegBaseUncheckedException;

/**
 * Generates STP registration ids: prefix + machine id + zero-padded sequence,
 * e.g. machine 10011 and sequence 42 gives 11001100000042.
 *
 * The sequence is a per-machine counter kept in REG.RID_SEQ, the same table the
 * kernel generator uses. Configuration is read from the application context on
 * every call instead of being fixed at startup.
 */
@Component
@Primary
public class StpRidGenerator implements RidGenerator<String> {

	private static final Logger LOGGER = AppConfig.getLogger(StpRidGenerator.class);

	private static final String ENABLED_KEY = "mosip.registration.rid.stp.enabled";
	private static final String PREFIX_KEY = "mosip.registration.rid.stp.prefix";
	private static final String LENGTH_KEY = "mosip.registration.rid.stp.length";
	private static final String SEQUENCE_INITIAL_VALUE_KEY = "mosip.registration.rid.stp.sequence-initial-value";
	private static final String PRID_NOT_START_WITH_KEY = "mosip.kernel.prid.not-start-with";

	private static final String DEFAULT_ENABLED = "true";
	private static final String DEFAULT_PREFIX = "1";
	private static final String DEFAULT_LENGTH = "14";
	private static final String DEFAULT_SEQUENCE_INITIAL_VALUE = "1";

	private static final String NUMERIC_REGEX = "\\d+";
	private static final int MIN_SEQUENCE_LENGTH = 4;
	/** RID_SEQ.CURR_SEQ_NO is an INTEGER, which holds any 9 digit value but not every 10 digit one. */
	private static final int MAX_SEQUENCE_LENGTH = 9;
	private static final String CREATED_BY = "SYSTEM";

	private static final String MAX_LOCAL_RID_QUERY = "SELECT MAX(APP_ID) FROM REG.REGISTRATION "
			+ "WHERE APP_ID LIKE ? AND LENGTH(APP_ID) = ?";

	@Autowired
	private RidRepository ridRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private RidGeneratorImpl kernelRidGenerator;

	@Override
	@Transactional
	public synchronized String generateId(String centreId, String machineId) {
		if (!isEnabled()) {
			return kernelRidGenerator.generateId(centreId, machineId);
		}

		String prefix = getPrefix();
		validatePrefix(prefix);
		if (!isNumeric(machineId)) {
			throw error(StpRidErrorCode.INVALID_MACHINE_ID, "machine id must be numeric but was '" + machineId + "'");
		}

		int ridLength = getLength();
		int sequenceLength = ridLength - prefix.length() - machineId.length();
		if (sequenceLength < MIN_SEQUENCE_LENGTH || sequenceLength > MAX_SEQUENCE_LENGTH) {
			throw error(StpRidErrorCode.INVALID_CONFIG, String.format(
					"sequence length must be between %d and %d but was %d (RID length %d, prefix '%s', machine id '%s')",
					MIN_SEQUENCE_LENGTH, MAX_SEQUENCE_LENGTH, sequenceLength, ridLength, prefix, machineId));
		}

		String ridStart = prefix + machineId;
		int sequence = nextSequence(ridStart, ridLength, sequenceLength);
		String rid = ridStart + String.format("%0" + sequenceLength + "d", sequence);
		LOGGER.info("Generated STP RID : {}", rid);
		return rid;
	}

	@Override
	public String generateId(String centreId, String machineId, int centerIdLength, int machineIdLength,
			int sequenceLength, int timestampLength) {
		return kernelRidGenerator.generateId(centreId, machineId, centerIdLength, machineIdLength, sequenceLength,
				timestampLength);
	}

	private int nextSequence(String ridStart, int ridLength, int sequenceLength) {
		long initialValue = getPositiveInt(SEQUENCE_INITIAL_VALUE_KEY, DEFAULT_SEQUENCE_INITIAL_VALUE);
		long highestLocalSequence = findHighestLocalSequence(ridStart, ridLength);
		try {
			Rid lastRid = ridRepository.findLastRid();
			long lastSequence = lastRid == null ? 0 : lastRid.getCurrentSequenceNo();
			long next = Math.max(Math.max(lastSequence + 1, initialValue), highestLocalSequence + 1);

			// Wrapping back to the start would reissue ids that are already in use.
			long maxSequence = (long) Math.pow(10, sequenceLength) - 1;
			if (next > maxSequence) {
				throw error(StpRidErrorCode.SEQUENCE_EXHAUSTED,
						"next sequence " + next + " is greater than the maximum " + maxSequence);
			}

			storeSequence(lastRid, (int) next);
			return (int) next;
		} catch (DataAccessException | DataAccessLayerException e) {
			throw new RegBaseUncheckedException(StpRidErrorCode.SEQUENCE_UPDATE_FAILED.getErrorCode(),
					StpRidErrorCode.SEQUENCE_UPDATE_FAILED.getErrorMessage(), e);
		}
	}

	private void storeSequence(Rid lastRid, int next) {
		if (lastRid == null) {
			Rid rid = new Rid();
			rid.setCurrentSequenceNo(next);
			rid.setCreatedBy(CREATED_BY);
			rid.setCreatedDateTime(LocalDateTime.now(ZoneId.of("UTC")));
			ridRepository.save(rid);
			return;
		}

		int updatedRows = ridRepository.updateRid(next, lastRid.getCurrentSequenceNo());
		if (updatedRows != 1) {
			throw error(StpRidErrorCode.SEQUENCE_UPDATE_FAILED,
					"expected to update 1 row but updated " + updatedRows);
		}
	}

	/**
	 * Finds the highest sequence used by this machine's local registrations, so the
	 * counter does not go back if RID_SEQ is emptied or reset.
	 *
	 * @return the highest sequence, or 0 if there is none or it cannot be read
	 */
	private long findHighestLocalSequence(String ridStart, int ridLength) {
		try {
			String highestRid = jdbcTemplate.queryForObject(MAX_LOCAL_RID_QUERY, String.class, ridStart + "%",
					ridLength);
			return highestRid == null ? 0 : Long.parseLong(highestRid.substring(ridStart.length()));
		} catch (RuntimeException e) {
			LOGGER.warn("Unable to read the highest local STP RID, continuing with RID_SEQ only", e);
			return 0;
		}
	}

	/**
	 * The prefix must start with a digit that a PRID never starts with. A PRID is
	 * also used as a registration id, so the two must not overlap.
	 */
	private static void validatePrefix(String prefix) {
		if (!isNumeric(prefix)) {
			throw error(StpRidErrorCode.INVALID_CONFIG, PREFIX_KEY + " must be numeric but was '" + prefix + "'");
		}

		Object pridNotStartWith = ApplicationContext.map().get(PRID_NOT_START_WITH_KEY);
		if (pridNotStartWith != null && Arrays.stream(pridNotStartWith.toString().split(","))
				.map(String::trim)
				.noneMatch(prefix.substring(0, 1)::equals)) {
			throw error(StpRidErrorCode.INVALID_CONFIG, PREFIX_KEY + " '" + prefix + "' can collide with a PRID, "
					+ PRID_NOT_START_WITH_KEY + " is '" + pridNotStartWith + "'");
		}
	}

	static boolean isEnabled() {
		return Boolean.parseBoolean(getConfig(ENABLED_KEY, DEFAULT_ENABLED));
	}

	static String getPrefix() {
		return getConfig(PREFIX_KEY, DEFAULT_PREFIX);
	}

	static int getLength() {
		return getPositiveInt(LENGTH_KEY, DEFAULT_LENGTH);
	}

	static boolean isNumeric(String value) {
		return value != null && value.matches(NUMERIC_REGEX);
	}

	private static int getPositiveInt(String key, String defaultValue) {
		String value = getConfig(key, defaultValue);
		int number;
		try {
			number = Integer.parseInt(value);
		} catch (NumberFormatException e) {
			number = 0;
		}
		if (number <= 0) {
			throw error(StpRidErrorCode.INVALID_CONFIG, key + " must be a positive integer but was '" + value + "'");
		}
		return number;
	}

	private static String getConfig(String key, String defaultValue) {
		Object value = ApplicationContext.map().get(key);
		return value == null || value.toString().trim().isEmpty() ? defaultValue : value.toString().trim();
	}

	private static RegBaseUncheckedException error(StpRidErrorCode errorCode, String detail) {
		return new RegBaseUncheckedException(errorCode.getErrorCode(), errorCode.getErrorMessage() + " : " + detail);
	}
}
