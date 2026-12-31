// Global app state + navigation context shared by pages.
export const state = {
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
    state.jobs.forEach((j) => { if (j.state === 'running' || j.state === 'queued')
        n++; });
    state.activeJobs = n;
}
