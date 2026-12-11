package io.mosip.registration.test.util.idgenerator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;
import org.springframework.jdbc.core.JdbcTemplate;

import io.mosip.kernel.idgenerator.rid.entity.Rid;
import io.mosip.kernel.idgenerator.rid.impl.RidGeneratorImpl;
import io.mosip.kernel.idgenerator.rid.repository.RidRepository;
import io.mosip.registration.context.ApplicationContext;
import io.mosip.registration.exception.RegBaseUncheckedException;
import io.mosip.registration.util.idgenerator.StpRidErrorCode;
import io.mosip.registration.util.idgenerator.StpRidGenerator;

public class StpRidGeneratorTest {

	private static final String ENABLED = "mosip.registration.rid.stp.enabled";
	private static final String PREFIX = "mosip.registration.rid.stp.prefix";
	private static final String LENGTH = "mosip.registration.rid.stp.length";
	private static final String INITIAL_VALUE = "mosip.registration.rid.stp.sequence-initial-value";
	private static final String PRID_NOT_START_WITH = "mosip.kernel.prid.not-start-with";

	private static final String CENTER_ID = "10001";
	private static final String MACHINE_ID = "10011";

	@Rule
	public MockitoRule mockitoRule = MockitoJUnit.rule();

	@InjectMocks
	private StpRidGenerator stpRidGenerator;

	@Mock
	private RidRepository ridRepository;

	@Mock
	private JdbcTemplate jdbcTemplate;

	@Mock
	private RidGeneratorImpl kernelRidGenerator;

	@Before
	public void setUp() {
		ApplicationContext.getInstance();
		clearConfig();
		ApplicationContext.map().put(ENABLED, "true");
		ApplicationContext.map().put(PREFIX, "1");
		ApplicationContext.map().put(LENGTH, "14");
		ApplicationContext.map().put(PRID_NOT_START_WITH, "0,1");
		when(ridRepository.updateRid(anyInt(), anyInt())).thenReturn(1);
	}

	@After
	public void clearConfig() {
		ApplicationContext.map().remove(ENABLED);
		ApplicationContext.map().remove(PREFIX);
		ApplicationContext.map().remove(LENGTH);
		ApplicationContext.map().remove(INITIAL_VALUE);
		ApplicationContext.map().remove(PRID_NOT_START_WITH);
	}

	@Test
	public void firstRidWithEmptyTable() {
		assertEquals("11001100000001", generate());

		assertEquals(1, savedSequence());
		verify(ridRepository, never()).updateRid(anyInt(), anyInt());
	}

	@Test
	public void continuesFromExistingSequence() {
		setLastSequence(41);

		assertEquals("11001100000042", generate());

		verify(ridRepository).updateRid(42, 41);
		verify(ridRepository, never()).save(any(Rid.class));
	}

	@Test
	public void continuesPastLeftoverKernelValue() {
		setLastSequence(99999);

		assertEquals("11001100100000", generate());

		verify(ridRepository).updateRid(100000, 99999);
	}

	@Test
	public void sequenceInitialValueRaisesCounter() {
		ApplicationContext.map().put(INITIAL_VALUE, "5000");
		setLastSequence(41);

		assertEquals("11001100005000", generate());

		verify(ridRepository).updateRid(5000, 41);
	}

	@Test
	public void localRegistrationsSeedCounterAfterReset() {
		when(jdbcTemplate.queryForObject(anyString(), eq(String.class), eq("110011%"), eq(14)))
				.thenReturn("11001100000250");

		assertEquals("11001100000251", generate());

		assertEquals(251, savedSequence());
	}

	@Test
	public void exhaustedSequenceThrows() {
		setLastSequence(99999999);

		assertGenerateFails(MACHINE_ID, StpRidErrorCode.SEQUENCE_EXHAUSTED);

		verify(ridRepository, never()).updateRid(anyInt(), anyInt());
	}

	@Test
	public void prefixAllowedForPridIsRejected() {
		ApplicationContext.map().put(PREFIX, "2");

		assertGenerateFails(MACHINE_ID, StpRidErrorCode.INVALID_CONFIG);
	}

	@Test
	public void nonNumericMachineIdThrows() {
		assertGenerateFails("1001A", StpRidErrorCode.INVALID_MACHINE_ID);
	}

	@Test
	public void failedSequenceUpdateThrows() {
		setLastSequence(41);
		when(ridRepository.updateRid(42, 41)).thenReturn(0);

		assertGenerateFails(MACHINE_ID, StpRidErrorCode.SEQUENCE_UPDATE_FAILED);
	}

	@Test
	public void disabledUsesKernelGenerator() {
		ApplicationContext.map().put(ENABLED, "false");
		String kernelRid = "10001100110000120261211101010";
		when(kernelRidGenerator.generateId(CENTER_ID, MACHINE_ID)).thenReturn(kernelRid);

		assertEquals(kernelRid, generate());

		verify(ridRepository, never()).findLastRid();
	}

	private String generate() {
		return stpRidGenerator.generateId(CENTER_ID, MACHINE_ID);
	}

	private void setLastSequence(int sequence) {
		Rid rid = new Rid();
		rid.setCurrentSequenceNo(sequence);
		when(ridRepository.findLastRid()).thenReturn(rid);
	}

	private int savedSequence() {
		ArgumentCaptor<Rid> captor = ArgumentCaptor.forClass(Rid.class);
		verify(ridRepository).save(captor.capture());
		return captor.getValue().getCurrentSequenceNo();
	}

	private void assertGenerateFails(String machineId, StpRidErrorCode expected) {
		try {
			stpRidGenerator.generateId(CENTER_ID, machineId);
		} catch (RegBaseUncheckedException e) {
			assertEquals(expected.getErrorCode(), e.getErrorCode());
			return;
		}
		fail("Expected " + expected.getErrorCode());
	}
}
