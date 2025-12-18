import React, { useState, useEffect } from 'react';
import './App.css'; // You can use the default App.css for basic styling

const API_BASE_URL = 'http://localhost:8080/api/tickets';

function App() {
  const [title, setTitle] = useState(''); // Started empty
  const [sender, setSender] = useState(''); // Started empty
  const [priority, setPriority] = useState(0);
  const [previewUrl, setPreviewUrl] = useState('');
  const [message, setMessage] = useState('');

  // Function to trigger ticket generation and update preview
  const generateAndRefresh = async () => {
    try {
      const generateResponse = await fetch(`${API_BASE_URL}/generate`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ title, sender, priority }),
      });
      const generateData = await generateResponse.json();
      setMessage(generateData.message);

      // Refresh the preview image by appending a timestamp to the URL
      setPreviewUrl(`${API_BASE_URL}/preview?t=${Date.now()}`);

    } catch (error) {
      setMessage(`Error generating ticket: ${error.message}`);
    }
  };

  // Function to trigger printing
  const printTicket = async () => {
    try {
      const printResponse = await fetch(`${API_BASE_URL}/print`, {
        method: 'POST',
      });
      const printData = await printResponse.json();
      setMessage(printData.message);
    } catch (error) {
      setMessage(`Error sending print job: ${error.message}`);
    }
  };

  // Initial generation on load
  useEffect(() => {
    generateAndRefresh();
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  // Added dependency array comment to satisfy linting rules

  return (
    <div className="App" style={{ maxWidth: '800px', margin: '0 auto', padding: '20px' }}>
      <div style={{ display: 'flex', gap: '20px' }}>
        
        {/* Input Form */}
        <div style={{ flex: 1 }}>
          <h2>Ticket Details</h2>
          <label style={{ display: 'block', margin: '10px 0 5px' }}>
            Title (Message):
            <textarea
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              onBlur={generateAndRefresh}
              rows="4"
              style={{ width: '100%', padding: '8px' }}
            />
          </label>

          <label style={{ display: 'block', margin: '10px 0 5px' }}>
            Sender:
            <input
              type="text"
              value={sender}
              onChange={(e) => setSender(e.target.value)}
              onBlur={generateAndRefresh}
              style={{ width: '100%', padding: '8px' }}
            />
          </label>

          <label style={{ display: 'block', margin: '10px 0 5px' }}>
            Priority:
            <select
              value={priority}
              onChange={(e) => {
                setPriority(Number(e.target.value));
                generateAndRefresh(); // Generate on change for select
              }}
              style={{ width: '100%', padding: '8px' }}
            >
              <option value={0}>0 - NONE</option>
              <option value={1}>1 - REGULAR (*)</option>
              <option value={2}>2 - CATEGORY (**)</option>
              <option value={3}>3 - IMPORTANT (***)</option>
            </select>
          </label>

          <button onClick={generateAndRefresh} style={{ padding: '10px 20px', margin: '10px 0', backgroundColor: 'lightblue', border: 'none' }}>
            Generate Preview
          </button>
          <button onClick={printTicket} style={{ padding: '10px 20px', margin: '10px', backgroundColor: 'lightgreen', border: 'none' }}>
            Print Ticket
          </button>
          {message && <p style={{ marginTop: '10px', fontWeight: 'bold' }}>{message}</p>}
        </div>

        {/* Preview Area */}
        <div style={{ flex: 1, border: '1px solid #ccc', padding: '10px', minHeight: '300px' }}>
          <h2>Ticket Preview</h2>
          {previewUrl ? (
            <img src={previewUrl} alt="Ticket Preview" style={{ width: '100%', height: 'auto', border: '1px dashed grey' }} />
          ) : (
            <p>Loading preview...</p>
          )}
        </div>
      </div>
    </div>
  );
}

export default App;