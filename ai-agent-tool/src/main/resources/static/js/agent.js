// ── Form submission & status polling ──────────────────────────────────────────

const form     = document.getElementById('analysisForm');
const submitBtn = document.getElementById('submitBtn');
const spinner  = document.getElementById('spinner');
const statusMsg = document.getElementById('statusMsg');

form.addEventListener('submit', async (e) => {
  e.preventDefault();

  const incidentNumber = document.getElementById('incidentNumber').value.trim();
  if (!incidentNumber) {
    setStatus('Please enter an incident number.', true);
    return;
  }

  setLoading(true);
  setStatus('Submitting analysis request…');

  const formData = new FormData(form);

  try {
    const resp = await fetch('/api/analyze', {
      method: 'POST',
      body: formData
    });

    if (!resp.ok) {
      const err = await resp.json();
      throw new Error(err.error || 'Server error ' + resp.status);
    }

    const data = await resp.json();
    setStatus('Analysis started. Fetching ticket and running AI…');

    // Begin polling
    pollStatus(data.incidentNumber, data.reportUrl);

  } catch (err) {
    setLoading(false);
    setStatus('Error: ' + err.message, true);
  }
});

function pollStatus(incidentNumber, reportUrl) {
  const interval = setInterval(async () => {
    try {
      const resp = await fetch('/api/status/' + encodeURIComponent(incidentNumber));
      const data = await resp.json();

      if (data.status === 'COMPLETE') {
        clearInterval(interval);
        setStatus('Analysis complete! Redirecting…');
        setTimeout(() => { window.location.href = reportUrl; }, 800);

      } else if (data.status === 'FAILED') {
        clearInterval(interval);
        setLoading(false);
        setStatus('Analysis failed: ' + (data.error || 'Unknown error'), true);

      } else {
        // IN_PROGRESS — keep polling
        setStatus('Running… (this may take 30–90 seconds)');
      }
    } catch (err) {
      // Network hiccup — keep trying
      console.warn('Poll error:', err);
    }
  }, 3000);
}

function setLoading(active) {
  submitBtn.disabled = active;
  spinner.classList.toggle('hidden', !active);
}

function setStatus(msg, isError = false) {
  statusMsg.textContent = msg;
  statusMsg.className = 'status-msg' + (isError ? ' error' : '');
}
