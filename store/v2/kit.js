// Documents shown in the store art, and the two bits of layout CSS can't do:
// fitting a 300x424 sheet into any box, and blueprint registration marks.
// Every name, company and figure here is invented.
const DOCS = {
  notes1: `<div class="paper lined"><div class="hand">
    <h3>Lecture 7 — Thermodynamics</h3>
    <div>1st law: <span class="box">ΔU = Q − W</span></div>
    <div>• Q &gt; 0 → heat into the gas</div>
    <div>• W &gt; 0 → work done BY the gas</div>
    <svg width="200" height="110" viewBox="0 0 200 110" style="display:block;margin:4px 0 0 6px" fill="none" stroke="#2c455d" stroke-width="1.4">
      <path d="M10 100 V6 M10 100 H196"/><text x="0" y="12" fill="#2c455d" stroke="none" font-size="11" font-family="Noteworthy">P</text>
      <text x="186" y="96" fill="#2c455d" stroke="none" font-size="11" font-family="Noteworthy">V</text>
      <path d="M30 18 C 60 60, 110 78, 180 86"/><path d="M30 38 C 64 70, 110 88, 180 94" stroke-dasharray="4 3"/>
      <text x="120" y="60" fill="#2c455d" stroke="none" font-size="10" font-family="Noteworthy">isotherm</text>
    </svg>
    <div>Isothermal: T const → ΔU = 0</div>
    <div>so Q = W  ✓</div>
    <div>Adiabatic: Q = 0 → ΔU = −W</div>
  </div></div>`,
  notes2: `<div class="paper lined"><div class="hand">
    <h3>Carnot cycle</h3>
    <div>2 isotherms + 2 adiabats</div>
    <div>efficiency <span class="box">η = 1 − Tc / Th</span></div>
    <div>eg. Th = 500 K, Tc = 300 K</div>
    <div>→ η = 1 − 0.6 = 40%</div>
    <div>no real engine beats this!!</div>
    <div>Refrigerator: COP = Tc / (Th − Tc)</div>
    <div>= 300 / 200 = 1.5</div>
    <div>★ on the exam — know the derivation</div>
  </div></div>`,
  notes3: `<div class="paper lined"><div class="hand">
    <h3>Entropy</h3>
    <div><span class="box">dS = δQrev / T</span></div>
    <div>2nd law: ΔS(universe) ≥ 0</div>
    <div>Ideal gas, isothermal:</div>
    <div>ΔS = nR ln(V2 / V1)</div>
    <div>Free expansion: W = 0, Q = 0</div>
    <div>but ΔS &gt; 0 (irreversible)</div>
    <div>→ see textbook §20.4</div>
  </div></div>`,
  notes4: `<div class="paper lined"><div class="hand">
    <h3>Problem set 7</h3>
    <div>Q1  n = 2 mol, T = 300 K</div>
    <div>V: 10 L → 20 L</div>
    <div>W = nRT ln 2</div>
    <div>= 2 × 8.314 × 300 × 0.693</div>
    <div>= <span class="box">3.46 kJ</span></div>
    <div>Q2  η = 1 − 280/560 = 50%</div>
    <div>Q3  ask TA about sign conv.</div>
  </div></div>`,
  assign: `<div class="paper"><div class="typed">
    <div class="meta">PHYS 204 · Thermal Physics · Fall term</div>
    <h2>Assignment 3 — Heat Engines</h2>
    <div class="meta">Student no. 2291 &nbsp;·&nbsp; Due Friday, 5 pm</div><hr>
    <h4>1. Efficiency of a Carnot engine</h4>
    <p>A Carnot engine operates between reservoirs at 560 K and 280 K. Its efficiency is η = 1 − Tc/Th = 1 − 280/560 = 0.50, so half of the heat drawn from the hot reservoir is converted to work.</p>
    <h4>2. Work in an isothermal expansion</h4>
    <p>For two moles of an ideal gas doubling its volume at 300 K, W = nRT ln(V₂/V₁) = 2 × 8.314 × 300 × ln 2 ≈ 3.46 kJ. Since the temperature is constant, ΔU = 0 and the heat absorbed equals the work done.</p>
    <h4>3. Entropy change</h4>
    <p>The entropy change of the gas is ΔS = nR ln 2 ≈ 11.5 J/K. In a free expansion between the same states ΔS is identical, because entropy is a state function — but no work is extracted.</p>
    <h4>4. Discussion</h4>
    <p>Real engines fall short of the Carnot limit because of friction, finite-rate heat transfer and non-quasistatic processes.</p>
  </div></div>`,
  contract: `<div class="paper"><div class="typed">
    <h2 style="text-align:center;letter-spacing:.06em">SERVICES AGREEMENT</h2>
    <div class="meta" style="text-align:center">Between Fernhill Studio (“Provider”) and Harbor &amp; Co. (“Client”)</div><hr>
    <h4>1. Scope of work</h4>
    <p>The Provider will design and deliver the brand identity described in Schedule A, including two rounds of revisions.</p>
    <h4>2. Fees and payment</h4>
    <p>The Client will pay the fees in Schedule B within 30 days of each invoice. Late amounts accrue interest at 1% per month.</p>
    <h4>3. Confidentiality</h4>
    <p>Each party will keep the other’s confidential information private and use it only to perform this Agreement.</p>
    <h4>4. Term and termination</h4>
    <p>Either party may end this Agreement with 30 days’ written notice. Work completed to that date will be paid for.</p>
    <div style="display:flex;gap:26px;margin-top:16px">
      <div style="flex:1"><div class="sign">J. Carter</div><hr style="margin:2px 0"><div class="meta">For the Provider</div></div>
      <div style="flex:1"><div class="sign"></div><hr style="margin:2px 0"><div class="meta">For the Client</div></div>
    </div>
  </div></div>`,
  proposal: `<div class="paper"><div class="typed">
    <div class="meta">FERNHILL STUDIO</div>
    <h2>Q3 Proposal — Harbor &amp; Co.</h2><hr>
    <h4>Summary</h4><p>A refreshed identity and website for the autumn launch, delivered in three phases over ten weeks.</p>
    <h4>Timeline</h4><p>Discovery · weeks 1–2<br>Design · weeks 3–7<br>Build and launch · weeks 8–10</p>
    <h4>Investment</h4><p>Identity 4,800 · Website 9,600 · Total 14,400</p>
  </div></div>`,
  receipt1: `<div class="paper"><div class="mono">
    <div class="c"><b>CITY CAB CO.</b><br>Trip receipt</div><div class="rule"></div>
    <div class="row"><span>Date</span><span>12 Sep</span></div>
    <div class="row"><span>From</span><span>Airport T2</span></div>
    <div class="row"><span>To</span><span>Harbor &amp; Co.</span></div>
    <div class="row"><span>Distance</span><span>18.4 km</span></div><div class="rule"></div>
    <div class="row"><span>Fare</span><span>32.60</span></div>
    <div class="row"><span>Tolls</span><span>4.00</span></div>
    <div class="row"><b>TOTAL</b><b>36.60</b></div><div class="rule"></div>
    <div class="c">Paid by card ****4471<br>Thank you</div>
  </div></div>`,
  receipt2: `<div class="paper"><div class="mono">
    <div class="c"><b>HOTEL GRANDVIEW</b><br>Guest folio #20918</div><div class="rule"></div>
    <div class="row"><span>Arrive</span><span>12 Sep</span></div>
    <div class="row"><span>Depart</span><span>14 Sep</span></div><div class="rule"></div>
    <div class="row"><span>Room x2</span><span>238.00</span></div>
    <div class="row"><span>Breakfast</span><span>36.00</span></div>
    <div class="row"><span>City tax</span><span>9.40</span></div>
    <div class="row"><b>BALANCE</b><b>283.40</b></div><div class="rule"></div>
    <div class="c">Settled 14 Sep</div>
  </div></div>`,
  receipt3: `<div class="paper"><div class="mono">
    <div class="c"><b>THE COPPER KETTLE</b><br>Table 6 · 2 guests</div><div class="rule"></div>
    <div class="row"><span>Soup of day</span><span>9.00</span></div>
    <div class="row"><span>Club sandwich</span><span>14.50</span></div>
    <div class="row"><span>Salad bowl</span><span>13.00</span></div>
    <div class="row"><span>Coffee x2</span><span>7.00</span></div><div class="rule"></div>
    <div class="row"><b>TOTAL</b><b>43.50</b></div>
    <div class="c" style="margin-top:8px">Client lunch — Harbor</div>
  </div></div>`,
};

document.querySelectorAll("[data-doc]").forEach((box) => {
  box.classList.add("fit");
  box.innerHTML = DOCS[box.dataset.doc];
  const paper = box.firstElementChild;
  const s = box.clientWidth / 300;
  paper.style.transform = `scale(${s})`;
  if (!box.style.height) box.style.height = `${424 * s}px`;
});
document.querySelectorAll(".bp").forEach((el) => {
  for (const c of ["tl", "tr", "bl", "br"]) {
    const m = document.createElement("i");
    m.className = `rm ${c}`;
    el.appendChild(m);
  }
});
