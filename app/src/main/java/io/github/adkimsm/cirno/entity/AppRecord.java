package io.github.adkimsm.cirno.entity;

import android.content.pm.ApplicationInfo;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.adkimsm.cirno.CommonConstants;
import io.github.adkimsm.cirno.utils.AutofillData;
import io.github.adkimsm.cirno.utils.CredentialData;
import io.github.adkimsm.cirno.utils.InputMethodData;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class AppRecord {
    private final String packageName;
    private final int userId;
    private final int uid;
    private final ApplicationInfo applicationInfo;
    private final List<ProcessRecord> processRecords = new CopyOnWriteArrayList<>();
    private volatile AppState appState;
    private volatile boolean frozen;
    // A freeze attempt reached its deadline but was held by service execution evidence.
    private volatile boolean serviceFreezeDeferred;
    private String lastFreezeSkipReason;
    private volatile AudioEvidenceSnapshot audioEvidenceSnapshot = AudioEvidenceSnapshot.inactive();
    private volatile LocationEvidenceSnapshot locationEvidenceSnapshot = LocationEvidenceSnapshot.inactive();
    private volatile RecordingEvidenceSnapshot recordingEvidenceSnapshot = RecordingEvidenceSnapshot.inactive();
    private volatile ServiceExecutionSnapshot serviceExecutionSnapshot = ServiceExecutionSnapshot.EMPTY;

    public AppRecord(ApplicationInfo applicationInfo) {
        this.packageName = applicationInfo.packageName;
        this.userId = PKGUtils.getUserId(applicationInfo.uid);
        this.uid = applicationInfo.uid;
        this.applicationInfo = applicationInfo;
        this.appState = new AppState();
    }

    public boolean isSystem() {
        return packageName == null || equals(InputMethodData.getCurrentInputMethodApp()) || AutofillData.hasActiveSession(this) || CredentialData.hasActiveSession(this) || PKGUtils.isSystemApp(applicationInfo) || CommonConstants.isWhitelistApps(packageName);
    }

    public String getPackageName() {
        return packageName;
    }

    public int getUserId() {
        return userId;
    }

    public int getUid() {
        return uid;
    }

    public ApplicationInfo getApplicationInfo() {
        return applicationInfo;
    }

    public List<ProcessRecord> getProcessRecords() {
        return processRecords;
    }

    public AppState getAppState() {
        return appState;
    }

    public boolean isFrozen() {
        return frozen;
    }

    public void setFrozen(boolean frozen) {
        this.frozen = frozen;
    }

    public boolean isServiceFreezeDeferred() { return serviceFreezeDeferred; }
    public void setServiceFreezeDeferred(boolean deferred) { serviceFreezeDeferred = deferred; }

    public boolean markFreezeSkipReason(String reasonKey) {
        if (Objects.equals(lastFreezeSkipReason, reasonKey))
            return false;
        lastFreezeSkipReason = reasonKey;
        return true;
    }

    public void clearLastFreezeSkipReason() {
        lastFreezeSkipReason = null;
    }

    public AudioEvidenceSnapshot getAudioEvidenceSnapshot() {
        return audioEvidenceSnapshot;
    }

    public LocationEvidenceSnapshot getLocationEvidenceSnapshot() {
        return locationEvidenceSnapshot;
    }

    public RecordingEvidenceSnapshot getRecordingEvidenceSnapshot() {
        return recordingEvidenceSnapshot;
    }

    public ServiceExecutionSnapshot getServiceExecutionSnapshot() { return serviceExecutionSnapshot; }
    public void setServiceExecutionSnapshot(ServiceExecutionSnapshot snapshot) {
        this.serviceExecutionSnapshot = snapshot;
    }

    public void setRecordingEvidenceSnapshot(RecordingEvidenceSnapshot snapshot) {
        recordingEvidenceSnapshot = snapshot;
    }

    public void setLocationEvidenceSnapshot(LocationEvidenceSnapshot snapshot) {
        locationEvidenceSnapshot = snapshot;
    }

    public void setAudioEvidenceSnapshot(AudioEvidenceSnapshot snapshot) {
        audioEvidenceSnapshot = snapshot == null ? AudioEvidenceSnapshot.inactive() : snapshot;
    }

    public String getPackageNameWithUser() {
        if (userId == 0)
            return packageName;
        return packageName + ":" + userId;
    }

    public void reset() {
        this.frozen = false;
        this.serviceFreezeDeferred = false;
        this.lastFreezeSkipReason = null;
        this.audioEvidenceSnapshot = AudioEvidenceSnapshot.inactive();
        this.locationEvidenceSnapshot = LocationEvidenceSnapshot.inactive();
        this.recordingEvidenceSnapshot = RecordingEvidenceSnapshot.inactive();
        this.serviceExecutionSnapshot = ServiceExecutionSnapshot.EMPTY;
        this.appState = new AppState();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == null)
            return false;
        if (obj == this)
            return true;
        if (obj instanceof AppRecord appRecord)
            return getUserId() == appRecord.getUserId() && getPackageName().equals(appRecord.getPackageName());
        return false;
    }

    @Override
    public int hashCode() {
        int userId = getUserId();
        String packageName = getPackageName();
        return ((Integer.hashCode(userId) + 59) * 59) + (packageName == null ? 43 : packageName.hashCode());
    }
}
