/**
 * Contractor data layer for the web.
 *
 * Mirrors the mobile app's contractor ViewModels (ContractorViewModels.kt),
 * SafetyStatusEngine.kt and ReportRepositoryImpl.kt so a contractor sees the same
 * numbers on the web as on their phone.
 */
import { useEffect, useMemo, useState } from 'react';
import {
  collection, query, where, orderBy, limit, onSnapshot, doc, getDocs, setDoc, updateDoc, deleteDoc,
} from 'firebase/firestore';
import { ref, onValue, remove } from 'firebase/database';
import { db, rtdb } from '../firebase';
import { formatPhoneWithCountryCode } from '../PhoneInput';
import { formatProfileName } from '../validation';
import { logActivity } from '../activityLogger';

// ------------------------------------------------------------------ constants

export const DEFAULT_THRESHOLDS = {
  heartRateHigh: 100,
  temperatureHigh: 38.0,
  offlineTimeoutSeconds: 12,
};

export const STATUS_COLOR = {
  NORMAL: '#16a34a',
  WARNING: '#d97706',
  DANGER: '#dc2626',
  EMERGENCY: '#9f1239',
  OFFLINE: '#94a3b8',
};

export const SEVERITY_COLOR = {
  WARNING: STATUS_COLOR.WARNING,
  DANGER: STATUS_COLOR.DANGER,
  EMERGENCY: STATUS_COLOR.EMERGENCY,
};

// --------------------------------------------------------------------- labels
// Same user-facing copy as ui/common/Labels.kt

export const STATUS_LABEL = {
  NORMAL: 'Normal', WARNING: 'Warning', DANGER: 'Danger', EMERGENCY: 'Emergency', OFFLINE: 'Offline',
};

export const STATUS_DETAIL = {
  NORMAL: 'Readings are within safe limits.',
  WARNING: 'A reading has crossed its warning threshold.',
  DANGER: 'A reading is at a dangerous level. Check on this worker.',
  EMERGENCY: 'Help has been requested or a fall went unanswered.',
  OFFLINE: 'The vest has stopped reporting. Last known data shown.',
};

export const ALERT_TYPE_LABEL = {
  HEART_RATE_WARNING: 'High heart rate',
  TEMPERATURE_WARNING: 'High body temperature',
  FALL_DETECTED: 'Fall detected',
  INACTIVITY: 'No movement',
  EMERGENCY_REQUEST: 'Worker Trigger',
  NO_SAFETY_RESPONSE: 'No response to check',
  VEST_OFFLINE: 'Vest offline',
  LOW_BATTERY: 'Low vest battery',
};

export const ALERT_TYPE_DETAIL = {
  HEART_RATE_WARNING: 'Heart rate stayed above the safe range.',
  TEMPERATURE_WARNING: 'Body temperature stayed above the safe range.',
  FALL_DETECTED: "The vest's motion sensor registered a fall.",
  INACTIVITY: 'No movement for longer than the inactivity limit.',
  EMERGENCY_REQUEST: 'Worker Trigger. Please check with Worker.',
  NO_SAFETY_RESPONSE: 'The worker did not acknowledge a safety check.',
  VEST_OFFLINE: 'The vest stopped sending readings.',
  LOW_BATTERY: 'The vest battery needs charging to keep monitoring.',
};

export const SEVERITY_LABEL = { WARNING: 'Warning', DANGER: 'Danger', EMERGENCY: 'Emergency' };

export const MOTION_LABEL = {
  MOVING: 'Moving', STATIONARY: 'Stationary', INACTIVE: 'Inactive',
  FALL_DETECTED: 'Fall detected', UNKNOWN: 'No data',
};

export const RESPONSE_LABEL = {
  NONE: 'No Actions',
  WAITING: 'Waiting for worker',
  ACKNOWLEDGED: 'Worker has Responded',
  EMERGENCY_REQUESTED: 'Help requested',
  NO_RESPONSE: 'Worker is in danger, please check with worker',
  ESCALATED: 'Escalated',
};

// -------------------------------------------------------------------- helpers

const upper = (v, fallback) => {
  const s = String(v ?? '').trim().toUpperCase();
  return s || fallback;
};

const num = (v) => {
  if (v === null || v === undefined || v === '') return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
};

export const toMillis = (v) => {
  if (v == null) return 0;
  if (typeof v === 'number') return v;
  if (typeof v.toMillis === 'function') return v.toMillis();
  if (v instanceof Date) return v.getTime();
  if (typeof v === 'string') {
    const t = Date.parse(v);
    return Number.isNaN(t) ? 0 : t;
  }
  if (typeof v.seconds === 'number') return v.seconds * 1000;
  return 0;
};

export const monthKey = (ms) => {
  const d = new Date(ms);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
};

export const monthLabel = (key) => {
  const [y, m] = key.split('-').map(Number);
  return new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
};

export const formatDateTime = (ms) => {
  if (!ms) return '—';
  return new Date(ms).toLocaleString(undefined, {
    day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit',
  });
};

export const timeAgo = (ms, now = Date.now()) => {
  if (!ms) return 'Never';
  const s = Math.max(0, Math.round((now - ms) / 1000));
  if (s < 60) return `${s}s ago`;
  const m = Math.round(s / 60);
  if (m < 60) return `${m}m ago`;
  const h = Math.round(m / 60);
  if (h < 24) return `${h}h ago`;
  return `${Math.round(h / 24)}d ago`;
};

export const initialsOf = (name, fallback = 'U') => {
  const parts = String(name || '').trim().split(/\s+/).filter(Boolean);
  const s = parts.slice(0, 2).map((p) => p[0]).join('').toUpperCase();
  return s || fallback;
};

export const plural = (n, one, many) => (n === 1 ? one : many);

// -------------------------------------------------------------------- mappers

export const toWorker = (snap) => {
  const d = snap.data();
  const firstName = d.firstName || '';
  const lastName = d.lastName || '';
  return {
    id: snap.id,
    firstName,
    lastName,
    fullName: `${firstName} ${lastName}`.trim() || snap.id,
    phone: formatPhoneWithCountryCode(d.phone || ''),
    floorNumber: (d.floorNumber && String(d.floorNumber).trim()) || null,
    jobPosition: (d.jobPosition && String(d.jobPosition).trim()) || null,
    photoUrl: d.photoUrl || null,
    siteId: d.siteId || null,
    assignedVestId: d.assignedVestId || null,
    active: d.active !== false,
  };
};

export const toIncident = (snap) => {
  const d = snap.data();
  const rawNotes = (d.resolutionNotes && String(d.resolutionNotes).trim()) || null;
  const rawOutcome = (d.outcome && String(d.outcome).trim()) || null;
  const isResolvedStatus = upper(d.status, '') === 'RESOLVED' || Boolean(d.resolvedAt);
  const effectiveNotes = rawNotes || rawOutcome || (isResolvedStatus ? 'Resolved' : null);
  return {
    id: snap.id,
    workerId: d.workerId || '',
    vestId: d.vestId || '',
    alertId: d.alertId || null,
    siteId: d.siteId || null,
    floorNumber: (d.floorNumber && String(d.floorNumber).trim()) || null,
    type: upper(d.type, 'VEST_OFFLINE'),
    severity: upper(d.severity, 'WARNING'),
    status: upper(d.status, effectiveNotes ? 'RESOLVED' : 'ACTIVE'),
    resolved: Boolean(effectiveNotes || isResolvedStatus),
    heartRate: num(d.heartRate),
    temperature: num(d.temperature),
    latitude: num(d.latitude),
    longitude: num(d.longitude),
    createdAt: toMillis(d.createdAt),
    outcome: effectiveNotes,
    resolutionNotes: effectiveNotes,
    resolvedBy: d.resolvedBy || null,
    resolvedAt: toMillis(d.resolvedAt) || null,
  };
};

export const toAlertRecord = (snap) => {
  const d = snap.data();
  const status = upper(d.status, 'ACTIVE');
  const rawNotes = (d.resolutionNotes && String(d.resolutionNotes).trim()) || null;
  const isResolved = status === 'RESOLVED' || Boolean(d.resolvedAt) || Boolean(rawNotes);
  return {
    id: snap.id,
    workerId: d.workerId || '',
    vestId: d.vestId || '',
    incidentId: d.incidentId || null,
    siteId: d.siteId || null,
    floorNumber: (d.floorNumber && String(d.floorNumber).trim()) || null,
    type: upper(d.type, 'VEST_OFFLINE'),
    severity: upper(d.severity, 'WARNING'),
    status,
    resolved: isResolved,
    resolutionNotes: rawNotes || (isResolved ? 'Resolved' : null),
    resolvedBy: d.resolvedBy || null,
    resolvedAt: toMillis(d.resolvedAt) || null,
    createdAt: toMillis(d.createdAt),
  };
};

export const toUser = (snap) => {
  const d = snap.data();
  const firstName = d.firstName || '';
  const middleName = d.middleName || '';
  const lastName = d.lastName || '';
  const suffix = d.suffix || '';
  return {
    uid: snap.id,
    firstName,
    middleName,
    lastName,
    suffix,
    fullName: formatProfileName({ firstName, middleName, lastName, suffix }),
    email: d.email || '',
    phone: formatPhoneWithCountryCode(d.phone || ''),
    role: d.role || '',
    contractorId: d.contractorId || null,
    siteId: d.siteId || null,
    active: d.active !== false,
  };
};

const toReading = (val) => {
  if (!val) return null;
  const rawLat = num(val.latitude) ?? num(val.gps_lat) ?? num(val.lat);
  const rawLng = num(val.longitude) ?? num(val.gps_lng) ?? num(val.lng);
  const hasValidGps = rawLat != null && rawLng != null
    && (Math.abs(rawLat) > 0.0001 || Math.abs(rawLng) > 0.0001);
  const ts = num(val.timestampServer) || num(val.timestamp) || num(val.lastSeenServer) || num(val.lastSeen) || 0;
  return {
    vestId: val.vestId || '',
    workerId: val.workerId || val.assignedWorkerId || '',
    heartRate: num(val.heartRate),
    temperature: num(val.temperature),
    motionState: upper(val.motionState, 'UNKNOWN'),
    fallDetected: val.fallDetected === true,
    latitude: hasValidGps ? rawLat : null,
    longitude: hasValidGps ? rawLng : null,
    locationSource: hasValidGps && typeof val.locationSource === 'string' ? val.locationSource.toUpperCase() : null,
    locationAccuracyM: hasValidGps ? num(val.locationAccuracyM) : null,
    gpsSats: num(val.gpsSats),
    battery: num(val.battery),
    safetyResponse: upper(val.safetyResponse, 'NONE'),
    timestamp: ts,
  };
};

// ---------------------------------------------------------- safety evaluation
// Port of domain/safety/SafetyStatusEngine.kt

const EMERGENCY_RESPONSES = ['EMERGENCY_REQUESTED', 'NO_RESPONSE', 'ESCALATED'];

export function isStale(reading, t = DEFAULT_THRESHOLDS, now = Date.now()) {
  if (!reading || reading.timestamp <= 0) return true;
  return (now - reading.timestamp) / 1000 > t.offlineTimeoutSeconds;
}

export function evaluateStatus(reading, t = DEFAULT_THRESHOLDS, now = Date.now()) {
  if (!reading) return 'OFFLINE';
  if (isStale(reading, t, now)) return 'OFFLINE';
  if (EMERGENCY_RESPONSES.includes(reading.safetyResponse)) return 'EMERGENCY';
  if (reading.fallDetected || reading.motionState === 'FALL_DETECTED') return 'DANGER';
  const hrHigh = reading.heartRate != null && reading.heartRate > t.heartRateHigh;
  const tempHigh = reading.temperature != null && reading.temperature > t.temperatureHigh;
  if (hrHigh || tempHigh || reading.motionState === 'INACTIVE') return 'WARNING';
  return 'NORMAL';
}

// ------------------------------------------------------------ monthly reports
// Port of ReportRepositoryImpl.monthlyReports — newest month first.

export function buildMonthlyReports(incidents, activeWorkers) {
  const byMonth = {};
  incidents.forEach((i) => {
    const k = monthKey(i.createdAt);
    (byMonth[k] = byMonth[k] || []).push(i);
  });
  const now = new Date();
  const currentKey = monthKey(new Date(now.getFullYear(), now.getMonth(), 1).getTime());
  const keys = Array.from(
    new Set([currentKey, ...Object.keys(byMonth).filter((k) => k >= currentKey)]),
  ).sort((a, b) => b.localeCompare(a));

  return keys.map((key) => {
    const list = byMonth[key] || [];
    const ratio = activeWorkers === 0 ? 0 : Math.floor((list.length * 100) / (activeWorkers * 30));
    const safety = activeWorkers === 0 ? 100 : 100 - Math.min(100, Math.max(0, ratio));
    return {
      monthKey: key,
      totalIncidents: list.length,
      safetyPercentage: safety,
      activeWorkers,
      warningCount: list.filter((i) => i.severity === 'WARNING').length,
      dangerCount: list.filter((i) => i.severity === 'DANGER').length,
      emergencyCount: list.filter((i) => i.severity === 'EMERGENCY').length,
    };
  });
}

// ---------------------------------------------------------------------- hooks

/**
 * Live contractor data: workers, their vest readings, incidents (merged with alerts) and thresholds.
 * Equivalent to ContractorDashboardViewModel + WorkerDirectoryViewModel combined.
 */
export function useContractorData(contractorId) {
  const [workers, setWorkers] = useState([]);
  const [workersLoading, setWorkersLoading] = useState(true);
  const [workersError, setWorkersError] = useState(null);

  // vestId -> assignedWorkerId for vests registered in a company directory. Used to hide
  // stale worker.assignedVestId links left behind by deleted / returned vests.
  const [vestOwners, setVestOwners] = useState(null);

  const [rawIncidents, setRawIncidents] = useState([]);
  const [alertsMap, setAlertsMap] = useState({});
  const [incidentsLoading, setIncidentsLoading] = useState(true);
  const [incidentsError, setIncidentsError] = useState(null);

  const [thresholds, setThresholds] = useState(DEFAULT_THRESHOLDS);
  const [readings, setReadings] = useState({});
  const [now, setNow] = useState(Date.now());

  // Re-evaluate staleness periodically, so a silent vest flips to Offline in real time.
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 2_000);
    return () => clearInterval(t);
  }, []);

  useEffect(() => {
    if (!contractorId) return undefined;
    const q = query(collection(db, 'workers'), where('contractorId', '==', contractorId));
    return onSnapshot(
      q,
      (qs) => {
        setWorkers(qs.docs.map(toWorker));
        setWorkersLoading(false);
        setWorkersError(null);
      },
      (err) => {
        console.error('Workers listener failed:', err);
        setWorkersError(err.message);
        setWorkersLoading(false);
      },
    );
  }, [contractorId]);

  useEffect(() => onSnapshot(
    collection(db, 'vests'),
    (qs) => {
      const map = {};
      qs.docs.forEach((d) => {
        const v = d.data() || {};
        if (v.inCompanyDirectory === true) map[d.id] = v.assignedWorkerId || null;
      });
      setVestOwners(map);
    },
    () => setVestOwners(null),
  ), []);

  // A worker only has a vest if that vest still exists and points back to them.
  const validatedWorkers = useMemo(() => (vestOwners == null
    ? workers
    : workers.map((w) => (
      w.assignedVestId && vestOwners[w.assignedVestId] !== w.id
        ? { ...w, assignedVestId: null }
        : w
    ))), [workers, vestOwners]);

  useEffect(() => {
    if (!contractorId) return undefined;
    const q = query(
      collection(db, 'incidents'),
      where('contractorId', '==', contractorId),
      orderBy('createdAt', 'desc'),
      limit(500),
    );
    return onSnapshot(
      q,
      (qs) => {
        setRawIncidents(qs.docs.map(toIncident));
        setIncidentsLoading(false);
        setIncidentsError(null);
      },
      (err) => {
        console.error('Incidents listener failed:', err);
        setIncidentsError(err.message);
        setIncidentsLoading(false);
      },
    );
  }, [contractorId]);

  // Also subscribe to the contractor's alerts so that any alert resolved by an SSO
  // (with resolutionNotes) immediately marks the linked incident as resolved/closed.
  useEffect(() => {
    if (!contractorId) return undefined;
    const q = query(
      collection(db, 'alerts'),
      where('contractorId', '==', contractorId),
      limit(500),
    );
    return onSnapshot(
      q,
      (qs) => {
        const byId = {};
        qs.docs.forEach((d) => {
          byId[d.id] = toAlertRecord(d);
        });
        setAlertsMap(byId);
      },
      (err) => {
        console.warn('Contractor alerts listener warning:', err.message);
      },
    );
  }, [contractorId]);

  // Merge incidents with alerts and worker floor numbers so resolved alerts in SSO always show as Closed with Resolution Notes
  const incidents = useMemo(() => {
    const workerFloorById = {};
    workers.forEach((w) => {
      if (w.floorNumber) workerFloorById[w.id] = w.floorNumber;
    });
    return rawIncidents.map((inc) => {
      const linkedAlert = alertsMap[inc.alertId || inc.id] || alertsMap[inc.id];
      const floorNumber = inc.floorNumber || linkedAlert?.floorNumber || workerFloorById[inc.workerId] || null;
      if (linkedAlert && linkedAlert.resolved) {
        const mergedNotes = inc.resolutionNotes || linkedAlert.resolutionNotes || inc.outcome || 'Resolved';
        // Backfill Firestore incident doc if it was still unclosed in Firestore
        if (!inc.resolved) {
          updateDoc(doc(db, 'incidents', inc.id), {
            status: 'RESOLVED',
            outcome: mergedNotes,
            resolutionNotes: mergedNotes,
            resolvedBy: inc.resolvedBy || linkedAlert.resolvedBy || null,
            ...(floorNumber ? { floorNumber } : {}),
          }).catch(() => {});
        }
        return {
          ...inc,
          floorNumber,
          status: 'RESOLVED',
          resolved: true,
          outcome: mergedNotes,
          resolutionNotes: mergedNotes,
          resolvedBy: inc.resolvedBy || linkedAlert.resolvedBy || null,
          resolvedAt: inc.resolvedAt || linkedAlert.resolvedAt || null,
        };
      }
      return {
        ...inc,
        floorNumber,
      };
    }).sort((a, b) => b.createdAt - a.createdAt);
  }, [rawIncidents, alertsMap, workers]);

  useEffect(() => onSnapshot(
    doc(db, 'settings', 'thresholds'),
    (snap) => {
      if (!snap.exists()) return setThresholds(DEFAULT_THRESHOLDS);
      const d = snap.data();
      const rawOffline = num(d.offlineTimeoutSeconds);
      setThresholds({
        heartRateHigh: num(d.heartRateHigh) ?? DEFAULT_THRESHOLDS.heartRateHigh,
        temperatureHigh: num(d.temperatureHigh) ?? DEFAULT_THRESHOLDS.temperatureHigh,
        offlineTimeoutSeconds: (rawOffline != null && rawOffline > 0 && rawOffline < 60)
          ? rawOffline
          : DEFAULT_THRESHOLDS.offlineTimeoutSeconds,
      });
      return undefined;
    },
    () => setThresholds(DEFAULT_THRESHOLDS),
  ), []);

  // Subscribe to liveReadings, liveReadingsByVest, and vestsLive so both worker-keyed and vest-keyed telemetry + GPS resolve cleanly.
  const [vestReadings, setVestReadings] = useState({});
  useEffect(() => {
    const u1 = onValue(
      ref(rtdb, 'liveReadings'),
      (snap) => {
        const val = snap.val() || {};
        const parsed = {};
        Object.keys(val).forEach((k) => { parsed[k] = toReading(val[k]); });
        setReadings(parsed);
      },
      () => {},
    );
    const u2 = onValue(
      ref(rtdb, 'liveReadingsByVest'),
      (snap) => {
        const val = snap.val() || {};
        const parsed = {};
        Object.keys(val).forEach((k) => { parsed[k] = toReading(val[k]); });
        setVestReadings(parsed);
      },
      () => {},
    );
    return () => { u1(); u2(); };
  }, []);

  const liveWorkers = useMemo(() => validatedWorkers
    .map((w) => {
      const direct = readings[w.id] || null;
      const byVest = (w.assignedVestId && vestReadings[w.assignedVestId]) || null;
      let reading = direct || byVest;
      if (direct && byVest) {
        const primary = (byVest.timestamp >= direct.timestamp) ? byVest : direct;
        const secondary = (primary === byVest) ? direct : byVest;
        reading = {
          ...primary,
          heartRate: primary.heartRate ?? secondary.heartRate,
          temperature: primary.temperature ?? secondary.temperature,
          latitude: primary.latitude ?? secondary.latitude,
          longitude: primary.longitude ?? secondary.longitude,
          battery: primary.battery ?? secondary.battery,
        };
      }
      return {
        worker: w,
        reading,
        status: evaluateStatus(reading, thresholds, now),
        stale: isStale(reading, thresholds, now),
      };
    })
    .sort((a, b) => a.worker.fullName.localeCompare(b.worker.fullName)), [validatedWorkers, readings, vestReadings, thresholds, now]);

  return {
    loading: workersLoading || incidentsLoading,
    error: workersError || incidentsError,
    workers: validatedWorkers,
    liveWorkers,
    incidents,
    thresholds,
    now,
  };
}

/** Site Safety Officers belonging to this contractor (SsoListViewModel). */
export function useContractorSsos(contractorId) {
  const [state, setState] = useState({ loading: true, error: null, ssos: [] });
  useEffect(() => {
    if (!contractorId) return undefined;
    // `limit` is required by firestore.rules for contractor list queries.
    const q = query(
      collection(db, 'users'),
      where('role', '==', 'SSO'),
      where('contractorId', '==', contractorId),
      limit(200),
    );
    return onSnapshot(
      q,
      (qs) => setState({
        loading: false,
        error: null,
        ssos: qs.docs
          .map(toUser)
          .filter((u) => u.contractorId === contractorId)
          .sort((a, b) => (a.fullName || a.email).localeCompare(b.fullName || b.email)),
      }),
      (err) => setState({ loading: false, error: err.message, ssos: [] }),
    );
  }, [contractorId]);
  return state;
}

/**
 * Project sites owned by this contractor (`projects` collection; an SSO's
 * `siteId` is the project's document id). Mirrors ProjectRepositoryImpl.
 */
export function useContractorSites(contractorId) {
  const [state, setState] = useState({ loading: true, sites: [] });
  useEffect(() => {
    if (!contractorId) return undefined;
    const q = query(collection(db, 'projects'), where('contractorId', '==', contractorId));
    return onSnapshot(
      q,
      (qs) => setState({
        loading: false,
        sites: qs.docs
          .map((d) => {
            const v = d.data();
            const address = v.address || v.location || '';
            return {
              id: d.id,
              projectId: v.projectId || d.id,
              name: v.name || d.id,
              location: address,
              address,
              startDate: v.startDate || '',
              durationMonths: v.durationMonths != null && v.durationMonths !== '' ? Number(v.durationMonths) : null,
              active: v.active !== false,
              createdAt: toMillis(v.createdAt),
            };
          })
          .filter((s) => s.active)
          .sort((a, b) => a.name.localeCompare(b.name)),
      }),
      (err) => {
        console.error('Sites listener failed:', err);
        setState({ loading: false, sites: [] });
      },
    );
  }, [contractorId]);
  return state;
}

/** Friendly site name for a siteId, falling back to the raw id. */
export const siteLabel = (sites, siteId) => {
  if (!siteId) return 'No site assigned';
  const site = sites.find((s) => s.id === siteId);
  return site ? site.name : siteId;
};

/**
 * Creates a contractor-scoped project site in Firestore `projects/{siteId}`.
 */
export async function createContractorSite({
  contractorId,
  organizationId = null,
  organizationName = null,
  name,
  address = '',
  startDate = '',
  durationMonths = null,
}) {
  const cleanName = String(name || '').trim();
  const cleanAddress = String(address || '').trim();
  const cleanStartDate = String(startDate || '').trim();
  const cleanDuration =
    durationMonths != null && durationMonths !== '' && Number.isFinite(Number(durationMonths))
      ? Number(durationMonths)
      : null;

  const slug = cleanName.toUpperCase().replace(/[^A-Z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 16) || 'SITE';
  const siteDocRef = doc(collection(db, 'projects'));
  const siteId = `${slug}-${siteDocRef.id.slice(0, 5).toUpperCase()}`;

  await setDoc(doc(db, 'projects', siteId), {
    projectId: siteId,
    name: cleanName,
    location: cleanAddress,
    address: cleanAddress,
    startDate: cleanStartDate || null,
    durationMonths: cleanDuration,
    contractorId,
    organizationId: organizationId || null,
    organizationName: organizationName || null,
    active: true,
    createdAt: new Date(),
  });
  await logActivity(
    `Contractor created project site: ${cleanName} (${siteId})`,
    null,
    organizationId || null,
  );
  return siteId;
}

/**
 * Updates an existing contractor project site in Firestore `projects/{siteId}`.
 */
export async function updateContractorSite({
  siteId,
  organizationId = null,
  name,
  address = '',
  startDate = '',
  durationMonths = null,
}) {
  if (!siteId) throw new Error('Missing project site ID.');
  const cleanName = String(name || '').trim();
  const cleanAddress = String(address || '').trim();
  const cleanStartDate = String(startDate || '').trim();
  const cleanDuration =
    durationMonths != null && durationMonths !== '' && Number.isFinite(Number(durationMonths))
      ? Number(durationMonths)
      : null;

  await updateDoc(doc(db, 'projects', siteId), {
    name: cleanName,
    location: cleanAddress,
    address: cleanAddress,
    startDate: cleanStartDate || null,
    durationMonths: cleanDuration,
    updatedAt: new Date(),
  });
  await logActivity(
    `Contractor updated project site: ${cleanName} (${siteId})`,
    null,
    organizationId || null,
  );
}

/**
 * Deletes a contractor project site (`projects/{siteId}`) and clears `siteId`
 * on any assigned SSOs or workers belonging to this contractor.
 */
export async function deleteContractorSite({
  siteId,
  siteName = '',
  contractorId = null,
  organizationId = null,
}) {
  if (!siteId) throw new Error('Missing project site ID.');

  if (contractorId) {
    const [ssoRes, workerRes] = await Promise.allSettled([
      getDocs(query(collection(db, 'users'), where('contractorId', '==', contractorId), limit(200))),
      getDocs(query(collection(db, 'workers'), where('contractorId', '==', contractorId))),
    ]);

    const unlinks = [];
    if (ssoRes.status === 'fulfilled') {
      ssoRes.value.docs.forEach((d) => {
        if (d.data()?.siteId === siteId) {
          unlinks.push(updateDoc(doc(db, 'users', d.id), { siteId: null }));
        }
      });
    } else {
      console.warn('Skipping SSO siteId unlink query:', ssoRes.reason);
    }
    if (workerRes.status === 'fulfilled') {
      workerRes.value.docs.forEach((d) => {
        if (d.data()?.siteId === siteId) {
          unlinks.push(updateDoc(doc(db, 'workers', d.id), { siteId: null }));
        }
      });
    } else {
      console.warn('Skipping worker siteId unlink query:', workerRes.reason);
    }
    if (unlinks.length > 0) {
      await Promise.allSettled(unlinks);
    }
  }

  await deleteDoc(doc(db, 'projects', siteId));
  await logActivity(
    `Contractor deleted project site: ${siteName || siteId} (${siteId})`,
    null,
    organizationId || null,
  );
}

/**
 * Deletes an SSO document in `users/{ssoUid}` along with all workers belonging
 * to that SSO (matching `createdBy`, `ssoId`, or the SSO's assigned `siteId`),
 * and unlinks any vests assigned to those workers.
 */
export async function deleteSsoWithWorkers({ contractorId, ssoUid, siteId = null }) {
  if (!ssoUid) return 0;

  let workerDocsToDelete = [];
  if (contractorId) {
    const q = query(collection(db, 'workers'), where('contractorId', '==', contractorId));
    const snap = await getDocs(q);
    workerDocsToDelete = snap.docs.filter((d) => {
      const w = d.data();
      return (
        w.createdBy === ssoUid
        || w.ssoId === ssoUid
        || (siteId && w.siteId === siteId)
      );
    });
  }

  for (const wSnap of workerDocsToDelete) {
    const workerId = wSnap.id;
    const w = wSnap.data();
    const assignedVest = typeof w.assignedVestId === 'string' ? w.assignedVestId.trim() : '';
    if (assignedVest) {
      try {
        await updateDoc(doc(db, 'vests', assignedVest), {
          assignedWorkerId: null,
          status: 'AVAILABLE',
          openAssignmentId: null,
        });
      } catch (e) {
        console.warn(`Failed to unlink vest ${assignedVest}:`, e);
      }
      await Promise.allSettled([
        remove(ref(rtdb, `vestsLive/${assignedVest}/assignedWorkerId`)),
        remove(ref(rtdb, `vestToWorker/${assignedVest}`)),
      ]);
    }
    await Promise.allSettled([
      remove(ref(rtdb, `workerToVest/${workerId}`)),
      remove(ref(rtdb, `liveReadings/${workerId}`)),
    ]);
    await deleteDoc(doc(db, 'workers', workerId));
  }

  await deleteDoc(doc(db, 'users', ssoUid));
  return workerDocsToDelete.length;
}
