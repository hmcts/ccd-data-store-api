package uk.gov.hmcts.ccd.domain.service.startevent;

import java.util.Set;
import uk.gov.hmcts.ccd.domain.model.callbacks.StartEventResult;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.AccessProfile;

public interface IsolatedStartEventOperation<T> extends StartEventOperation {
    record ClassifiedResult(StartEventResult result, Set<AccessProfile> profiles) { }

    /** Run defaults, TTL updates and callbacks without modifying the request-cached case. */
    T triggerStartOnCaseCopy(String caseReference, String eventId, Boolean ignoreWarning);
}
