import { useCallback, useEffect, useState } from 'react';
import { api } from '../api.js';
import { Message } from '../components.jsx';
import ApplicationsTab from './staff/ApplicationsTab.jsx';
import EmailTab from './staff/EmailTab.jsx';
import EventsTab from './staff/EventsTab.jsx';
import InquiriesTab from './staff/InquiriesTab.jsx';
import OverviewTab from './staff/OverviewTab.jsx';
import ProgramsTab from './staff/ProgramsTab.jsx';

const TABS = [
  ['overview', 'Overview'],
  ['inquiries', 'Inquiries'],
  ['applications', 'Applications'],
  ['email', 'Email'],
  ['events', 'Events'],
  ['programs', 'Programs'],
];

/** Admissions staff: one tab per group of use cases (UC-7 to UC-14). */
export default function StaffPage() {
  const [tab, setTab] = useState('overview');
  const [programs, setPrograms] = useState([]);
  const [events, setEvents] = useState([]);
  const [programsError, setProgramsError] = useState(null);
  const [eventsError, setEventsError] = useState(null);
  // "One person" email target, chosen with an Email button on another tab (UC-7 step 5, UC-10).
  const [emailTarget, setEmailTarget] = useState(null);

  const loadPrograms = useCallback(async () => {
    const res = await api.get('/api/staff/programs');
    if (res.ok) setPrograms(res.data);
    setProgramsError(res.ok ? null : `The list of programs could not be loaded. ${res.data.message}`);
  }, []);
  const loadEvents = useCallback(async () => {
    const res = await api.get('/api/staff/events');
    if (res.ok) setEvents(res.data);
    setEventsError(res.ok ? null : `The list of events could not be loaded. ${res.data.message}`);
  }, []);

  useEffect(() => {
    loadPrograms();
    loadEvents();
  }, [loadPrograms, loadEvents]);

  function emailOne(target) {
    setEmailTarget(target);
    setTab('email');
  }

  return (
    <>
      <div className="tabs" role="tablist" aria-label="Staff sections">
        {TABS.map(([id, label]) => (
          <button key={id} role="tab" type="button" aria-selected={tab === id} onClick={() => setTab(id)}>{label}</button>
        ))}
      </div>
      <div role="tabpanel">
        <Message text={programsError} kind="err" />
        <Message text={eventsError} kind="err" />
        {tab === 'overview' && <OverviewTab />}
        {tab === 'inquiries' && <InquiriesTab programs={programs} onEmail={emailOne} />}
        {tab === 'applications' && <ApplicationsTab programs={programs} onEmail={emailOne} />}
        {tab === 'email' && (
          <EmailTab programs={programs} events={events} target={emailTarget} onClearTarget={() => setEmailTarget(null)} />
        )}
        {tab === 'events' && <EventsTab events={events} reloadEvents={loadEvents} onEmail={emailOne} />}
        {tab === 'programs' && <ProgramsTab programs={programs} reloadPrograms={loadPrograms} />}
      </div>
    </>
  );
}
