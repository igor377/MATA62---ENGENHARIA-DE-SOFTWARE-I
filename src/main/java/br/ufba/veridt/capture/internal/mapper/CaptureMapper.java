package br.ufba.veridt.capture.internal.mapper;

import org.springframework.stereotype.Component;

import br.ufba.veridt.capture.internal.domain.CaptureSession;
import br.ufba.veridt.capture.internal.dto.CaptureResponse;

@Component
public class CaptureMapper {

	public CaptureResponse toResponse(CaptureSession session) {
		return new CaptureResponse(session.getId(), session.getRecordId(), session.getType(), session.getState(),
				session.getUrl(), session.getParts(), session.getCreditsDebited(), session.getCreditsRefunded(),
				session.getReason(), session.getStartedAt(), session.getFinishedAt());
	}

}
