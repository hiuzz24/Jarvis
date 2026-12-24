export type AmbientPosition = 'top-center' | 'bottom-center' | 'bottom-right' | 'free-float';

export const DEFAULT_AMBIENT_POSITION: AmbientPosition = 'top-center';
export const DEFAULT_KEEP_RUNNING_ON_CLOSE = true;

export const STORAGE_KEEP_RUNNING = 'nexa.sentient.keepRunningOnClose';
export const STORAGE_AMBIENT_POS_VERSION = 'nexa.sentient.ambientPositionVersion';
export const AMBIENT_POS_MIGRATION_VERSION = '3';
export const STORAGE_BG_NOTICE_SEEN = 'nexa.ambient.backgroundNoticeSeen.v1';
export const STORAGE_BG_NOTICE_PENDING = 'nexa.ambient.backgroundNoticePending.v1';
export const AMBIENT_BG_NOTICE_TEXT =
  'NEXA tiếp tục chạy nền. Nhấp biểu tượng khay hoặc nút mở rộng để quay lại Workspace';

export interface LocalDesktopPreferenceStrings {
  readonly keepRunningRaw: string | null;
  readonly ambientPositionRaw: string | null;
  readonly ambientPositionVersionRaw?: string | null;
}

export interface RemoteDesktopPreferenceSnapshot {
  readonly theme?: string | null;
  readonly motion?: string | null;
  readonly ambientPosition?: string | null;
  readonly alwaysListeningOptIn?: boolean;
  readonly backgroundOperation?: boolean;
  readonly keepRunning?: boolean;
}

export interface MergedDesktopPreferences {
  readonly keepRunningOnClose: boolean;
  readonly ambientPosition: AmbientPosition;
  readonly shouldSyncToExe: boolean;
  readonly migratedAmbientPosition: boolean;
}

export interface DesktopPreferencesPayloadInput {
  readonly theme: string;
  readonly motion: string;
  readonly ambientPosition: AmbientPosition;
  readonly alwaysListeningOptIn: boolean;
  readonly keepRunningOnClose: boolean;
}

export interface DesktopPreferencesPayload {
  readonly theme: string;
  readonly motion: string;
  readonly ambientPosition: AmbientPosition;
  readonly alwaysListeningOptIn: boolean;
  readonly backgroundOperation: boolean;
  readonly keepRunning: boolean;
}

export interface AmbientHideGuardExtra {
  readonly isAmbientRoute?: boolean;
  readonly alreadyHidden?: boolean;
  readonly suppressed?: boolean;
  readonly openingInFlight?: boolean;
}

function isExplicitAmbientPosition(raw: string | null | undefined): raw is AmbientPosition {
  return raw === 'top-center' || raw === 'bottom-center' || raw === 'bottom-right' || raw === 'free-float';
}

export function normalizeAmbientPosition(raw: string | null | undefined): AmbientPosition {
  return isExplicitAmbientPosition(raw) ? raw : DEFAULT_AMBIENT_POSITION;
}

/**
 * Performs a one-time migration from legacy desktop builds (<= 1040) that persisted
 * `bottom-center` by default, resetting once to `top-center` unless migration version
 * `'3'` has already been recorded.
 */
export function resolveInitialAmbientPosition(
  ambientPositionRaw: string | null | undefined,
  versionRaw: string | null | undefined,
): { readonly position: AmbientPosition; readonly migrated: boolean } {
  if (versionRaw !== AMBIENT_POS_MIGRATION_VERSION) {
    return { position: DEFAULT_AMBIENT_POSITION, migrated: true };
  }
  return { position: normalizeAmbientPosition(ambientPositionRaw), migrated: false };
}

export function effectiveAmbientPosition(position: AmbientPosition, supportsDrag: boolean): AmbientPosition {
  return position === 'free-float' && !supportsDrag ? 'bottom-center' : position;
}

export function parseStoredBoolean(raw: string | null | undefined, fallback: boolean): boolean {
  if (raw === 'true') return true;
  if (raw === 'false') return false;
  return fallback;
}

/**
 * Merges browser-persisted desktop preferences with the executable's snapshot.
 * Legacy 1039 builds default `backgroundOperation` to `false` and `ambientPosition`
 * to `bottom-center`, so upgrades default to keep-running + free-float unless the
 * user explicitly saved another preference.
 */
export function mergeDesktopPreferences(
  local: LocalDesktopPreferenceStrings,
  remote: RemoteDesktopPreferenceSnapshot | null,
  supportsDrag = true,
): MergedDesktopPreferences {
  let keepRunningOnClose = DEFAULT_KEEP_RUNNING_ON_CLOSE;
  if (local.keepRunningRaw === 'true') {
    keepRunningOnClose = true;
  } else if (local.keepRunningRaw === 'false') {
    keepRunningOnClose = false;
  } else if (typeof remote?.keepRunning === 'boolean') {
    keepRunningOnClose = remote.keepRunning;
  }

  const needsPosMigration = supportsDrag && local.ambientPositionVersionRaw !== AMBIENT_POS_MIGRATION_VERSION;
  let ambientPosition: AmbientPosition = DEFAULT_AMBIENT_POSITION;
  if (needsPosMigration) {
    ambientPosition = DEFAULT_AMBIENT_POSITION;
  } else if (isExplicitAmbientPosition(local.ambientPositionRaw)) {
    ambientPosition = local.ambientPositionRaw;
  } else if (remote?.ambientPosition === 'top-center' || remote?.ambientPosition === 'bottom-right' || remote?.ambientPosition === 'free-float') {
    ambientPosition = remote.ambientPosition;
  } else if (typeof remote?.keepRunning === 'boolean' && remote.ambientPosition === 'bottom-center') {
    ambientPosition = 'bottom-center';
  }

  ambientPosition = effectiveAmbientPosition(ambientPosition, supportsDrag);
  const shouldSyncToExe =
    !remote ||
    remote.backgroundOperation !== keepRunningOnClose ||
    remote.ambientPosition !== ambientPosition ||
    remote.keepRunning !== keepRunningOnClose;

  return {
    keepRunningOnClose,
    ambientPosition,
    shouldSyncToExe,
    migratedAmbientPosition: needsPosMigration,
  };
}

/** Emits both `backgroundOperation` (1039 compat) and `keepRunning` (Part 2). */
export function buildDesktopPreferencesPayload(
  input: DesktopPreferencesPayloadInput,
): DesktopPreferencesPayload {
  return {
    theme: input.theme,
    motion: input.motion,
    ambientPosition: input.ambientPosition,
    alwaysListeningOptIn: input.alwaysListeningOptIn,
    backgroundOperation: input.keepRunningOnClose,
    keepRunning: input.keepRunningOnClose,
  };
}

/**
 * Decides whether hiding the Workspace (MAIN) view should auto-open Ambient.
 * Rejects duplicate hide events, explicit mode switches, exits, and already-open Ambient.
 */
export function shouldOpenAmbientOnHide(
  keepRunning: boolean,
  isDesktop: boolean,
  ambientVisible: boolean,
  exiting: boolean,
  extra: AmbientHideGuardExtra = {},
): boolean {
  if (!keepRunning || !isDesktop || ambientVisible || exiting) {
    return false;
  }
  if (
    extra.isAmbientRoute ||
    extra.alreadyHidden ||
    extra.suppressed ||
    extra.openingInFlight
  ) {
    return false;
  }
  return true;
}

export function readStorageFlagSafe(
  storage: { getItem(key: string): string | null } | null | undefined,
  key: string,
): string | null {
  try {
    return storage ? storage.getItem(key) : null;
  } catch {
    return null;
  }
}

export function writeStorageFlagSafe(
  storage: { setItem(key: string, value: string): void } | null | undefined,
  key: string,
  value: string,
): boolean {
  try {
    if (!storage) return false;
    storage.setItem(key, value);
    return true;
  } catch {
    return false;
  }
}

export function removeStorageFlagSafe(
  storage: { removeItem(key: string): void } | null | undefined,
  key: string,
): boolean {
  try {
    if (!storage) return false;
    storage.removeItem(key);
    return true;
  } catch {
    return false;
  }
}
