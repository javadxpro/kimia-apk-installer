// Global app state + navigation context shared by pages.

import type { I18nKey, Lang } from './i18n';
import { t as translate } from './i18n';
import type { Bootstrap, ImportItem, Inspection, Job, RootStatus, Settings } from './types';

export type Page =
  | 'dashboard' | 'installer' | 'queue' | 'apps' | 'backups'
  | 'security' | 'tools' | 'root' | 'history' | 'settings';

export interface AppState {
  bootstrap: Bootstrap | null;
  settings: Settings | null;
  lang: Lang;
  root: RootStatus | null;
  jobs: Map<string, Job>;
  imports: ImportItem[];
  inspections: Map<string, Inspection>;
  activeJobs: number;
}

export const state: AppState = {
  bootstrap: null,
  settings: null,
  lang: 'en',
  root: null,
  jobs: new Map(),
  imports: [],
  inspections: new Map(),
  activeJobs: 0,
};

export function syncActiveJobs() {
  let n = 0;
  state.jobs.forEach((j) => { if (j.state === 'running' || j.state === 'queued') n++; });
  state.activeJobs = n;
}

export interface PageCtx {
  root: HTMLElement;
  lang: Lang;
  t: (key: I18nKey) => string;
  navigate: (page: Page, param?: unknown) => void;
  refresh: () => void;
  onCleanup: (fn: () => void) => void;
  param: unknown;
}
