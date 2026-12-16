import React, { useState, useEffect, useRef } from 'react';
import {
  FiLogIn, FiMenu, FiX,
  FiShield, FiActivity, FiMapPin, FiBell, FiPlus, FiMinus,
  FiCheckCircle, FiUsers, FiAlertTriangle, FiPhone,
  FiMail, FiLayers, FiSend, FiClipboard, FiSettings
} from 'react-icons/fi';
import { collection, addDoc } from 'firebase/firestore';
import { db } from './firebase';
import { useWebpageSettings } from './webpageConfig';
import { validateEmail, liveEmailError } from './validation';
import logo from './assets/bevest_logo.png';
import safetySlide1 from './assets/carousel/safety-1.jpg';
import safetySlide2 from './assets/carousel/safety-2.jpg';
import safetySlide3 from './assets/carousel/safety-3.jpg';
import './home.css';

const CURRENT_YEAR = new Date().getFullYear();

const CAROUSEL_SLIDES = [
  {
    src: safetySlide1,
    alt: 'Construction worker wearing safety harness and high-visibility gear on scaffolding'
  },
  {
    src: safetySlide2,
    alt: 'Construction safety crew inspecting elevated steel structure'
  },
  {
    src: safetySlide3,
    alt: 'Workers climbing steel roof trusses wearing safety vests and harnesses'
  }
];

const CAPABILITIES = [
  {
    id: 'vitals',
    title: 'Real-Time Heart Rate & Body Temperature Tracking',
    body: 'Continuously checks each worker\'s heart rate and body temperature throughout their shift. Warnings go out automatically if a worker\'s readings enter unsafe levels for their age group.'
  },
  {
    id: 'fall',
    title: 'Automatic Fall & Movement Detection',
    body: 'Watches for sudden drops, hard impacts, or a worker staying completely still for too long. If a fall occurs, the vest sounds an alert and notifies the safety team right away.'
  },
  {
    id: 'gnss',
    title: 'Live Jobsite Location Tracking',
    body: 'Uses built-in location tracking so Site Safety Officers can quickly find where a worker is on the jobsite map whenever urgent help is needed.'
  },
  {
    id: 'safety-handshake',
    title: 'Quick Check-Ins & Emergency SOS Button',
    body: 'Site Safety Officers can send a safety check-in alert to a worker\'s vest at any time. The worker simply presses the vest button to confirm they are okay, or holds it down for 3 seconds to call for emergency help.'
  }
];

const OBJECTIVES = [
  {
    num: '01',
    icon: FiClipboard,
    title: 'Identify On-Site Safety Challenges',
    text: 'To gather data on the challenges and difficulties encountered by construction workers, foremen, and site safety officers in monitoring workers\' physiological conditions and responding to emergencies on construction sites.'
  },
  {
    num: '02',
    icon: FiSettings,
    title: 'Define System Requirements',
    text: 'To determine the functional and technical requirements of the BeVest system, including wearable sensors, data transmission, and real-time monitoring features for construction safety management.'
  },
  {
    num: '03',
    icon: FiLayers,
    title: 'Build the Integrated Safety Vest',
    text: 'To develop the BeVest system by integrating heart rate and body temperature monitoring, motion detection, fall detection, GPS-based location tracking, the safety response button, and a live monitoring dashboard using IoT technology.'
  },
  {
    num: '04',
    icon: FiBell,
    title: 'Automate Safety Response Alerts',
    text: 'To implement a Safety Response Feature that is automatically triggered when predefined physiological thresholds are exceeded or a fall is detected.'
  }
];

const SCOPE_ITEMS = [
  {
    icon: FiShield,
    title: 'Wearable Safety Monitoring System',
    text: 'Development of BeVest, an IoT-based wearable safety monitoring system designed to improve worker safety in construction environments.'
  },
  {
    icon: FiUsers,
    title: 'Four Major User Roles',
    text: 'Consists of four major user roles: Administrator; Contractors; Site Safety Officers; Construction Workers and Foremen.'
  },
  {
    icon: FiActivity,
    title: 'Real-Time Monitoring & Emergency Alerts',
    text: 'Provides real-time monitoring of workers\' heart rate and body temperature, motion and fall detection, GPS-based location tracking, and emergency notifications through a wearable safety vest equipped with a safety response button.'
  }
];

const LIMITATIONS = [
  'External factors such as internet connectivity, GPS signal availability, and battery life.',
  'Heart rate and body temperature readings are intended solely for monitoring purposes.',
  'Motion detection and fall detection are designed to monitor work incidents based on predefined sensor thresholds, and may not detect every incident with complete accuracy.',
  'GPS module provides only the worker\'s approximate location.',
  'Effectiveness of the safety response button depends on the worker\'s physical ability to respond at the time an alert is generated.'
];

const HomePage = ({ onNavigateLogin }) => {
  const { settings: webpageConfig } = useWebpageSettings();

  const [currentSlide, setCurrentSlide] = useState(0);
  const [activeNav, setActiveNav] = useState('home');
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [openAccordion, setOpenAccordion] = useState('vitals');
  const [isScrolled, setIsScrolled] = useState(false);
  const [headerSpacerHeight, setHeaderSpacerHeight] = useState(140);
  const headerShellRef = useRef(null);

  // Order Now Modal state
  const [showOrderModal, setShowOrderModal] = useState(false);
  const [orderCompany, setOrderCompany] = useState('');
  const [orderName, setOrderName] = useState('');
  const [orderEmail, setOrderEmail] = useState('');
  const [orderPhone, setOrderPhone] = useState('');
  const [orderQty, setOrderQty] = useState(10);
  const [orderNotes, setOrderNotes] = useState('');
  const [orderSubmitting, setOrderSubmitting] = useState(false);
  const [orderSubmitted, setOrderSubmitted] = useState(false);
  const [orderAttempted, setOrderAttempted] = useState(false);
  const [orderError, setOrderError] = useState('');

  // Auto-advance construction safety carousel every 5 seconds
  useEffect(() => {
    const timer = setInterval(() => {
      setCurrentSlide((prev) => (prev + 1) % CAROUSEL_SLIDES.length);
    }, 5000);
    return () => clearInterval(timer);
  }, []);

  // Keep fixed header spacer sized to the unscrolled header height without causing scroll jump
  useEffect(() => {
    const el = headerShellRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    const updateHeight = () => {
      if (window.scrollY <= 50 && el) {
        setHeaderSpacerHeight(el.offsetHeight);
      }
    };
    updateHeight();
    const observer = new ResizeObserver(updateHeight);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  // Track scroll state for minimized sticky header + active section highlight
  useEffect(() => {
    const sectionIds = ['home', 'objectives', 'scope', 'contact'];
    const handleScroll = () => {
      const y = window.scrollY;
      setIsScrolled(y > 50);

      const triggerOffset = 140;
      let current = 'home';
      for (const id of sectionIds) {
        const el = document.getElementById(id);
        if (el && el.getBoundingClientRect().top <= triggerOffset) {
          current = id;
        }
      }
      setActiveNav(current);
    };

    handleScroll();
    window.addEventListener('scroll', handleScroll, { passive: true });
    return () => window.removeEventListener('scroll', handleScroll);
  }, []);

  const scrollToSection = (sectionId) => {
    setActiveNav(sectionId);
    setMobileNavOpen(false);
    const el = document.getElementById(sectionId);
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  };

  const handleOpenOrder = () => {
    setOrderSubmitted(false);
    setOrderAttempted(false);
    setOrderError('');
    setShowOrderModal(true);
  };

  const handleSubmitOrder = async (e) => {
    e.preventDefault();
    setOrderAttempted(true);
    if (!orderCompany.trim() || !orderName.trim() || !orderEmail.trim() || !orderPhone.trim()) {
      setOrderError('Please fill in your company, name, email, and contact number.');
      return;
    }
    const emailErr = validateEmail(orderEmail);
    if (emailErr) {
      setOrderError(emailErr);
      return;
    }

    setOrderSubmitting(true);
    setOrderError('');
    try {
      await addDoc(collection(db, 'vestOrders'), {
        company: orderCompany.trim(),
        contactName: orderName.trim(),
        email: orderEmail.trim(),
        phone: orderPhone.trim(),
        quantity: Number(orderQty) || 1,
        notes: orderNotes.trim(),
        status: 'Pending',
        createdAt: new Date()
      });
      setOrderSubmitted(true);
      setOrderCompany('');
      setOrderName('');
      setOrderEmail('');
      setOrderPhone('');
      setOrderQty(10);
      setOrderNotes('');
    } catch (err) {
      console.warn('Order save note:', err.message);
      setOrderError('Unable to submit order online right now. Please reach us directly via Call Us or Email Us.');
    } finally {
      setOrderSubmitting(false);
    }
  };

  return (
    <div className="bevest-home-page">
      {/* FIXED HEADER & NAVIGATION SHELL (Minimizes cleanly on scroll) */}
      <div
        ref={headerShellRef}
        className={`home-header-shell ${isScrolled ? 'scrolled' : ''}`}
      >
        {/* 1. TOP UTILITY HEADER BAR (White) */}
        <header className="home-topbar">
          <div className="home-container home-topbar-inner">
            <div className="home-brand" onClick={() => scrollToSection('home')}>
              <img src={logo} alt="BeVest Logo" className="home-brand-logo" />
              <div className="home-brand-text">
                <div className="home-brand-name">
                  Be<span>Vest</span>
                </div>
                <span className="home-brand-tagline">Monitor · Protect · Save Lives</span>
              </div>
            </div>

            <div className="home-topbar-right">
              <div className="home-info-list">
                <div className="home-info-item">
                  <span className="home-info-label">Call Us</span>
                  <a
                    href={`tel:${(webpageConfig.callUs || '').replace(/\s+/g, '')}`}
                    className="home-info-value"
                  >
                    {webpageConfig.callUs}
                  </a>
                </div>

                <div className="home-info-item">
                  <span className="home-info-label">Email Us</span>
                  <a
                    href={`mailto:${webpageConfig.emailUs || ''}`}
                    className="home-info-value"
                  >
                    {webpageConfig.emailUs}
                  </a>
                </div>
              </div>

              <button
                type="button"
                className="home-login-btn"
                onClick={onNavigateLogin}
                aria-label="Login"
                title="Login"
              >
                <FiLogIn /> <span className="home-login-text">Login</span>
              </button>
            </div>
          </div>
        </header>

        {/* 2. DARK NAVIGATION BAR */}
        <nav className="home-navbar" aria-label="Primary Navigation">
          <div className="home-container home-navbar-inner">
            <button
              type="button"
              className="home-mobile-menu-btn"
              onClick={() => setMobileNavOpen(!mobileNavOpen)}
              aria-label="Toggle Menu"
              aria-expanded={mobileNavOpen}
            >
              {mobileNavOpen ? <FiX /> : <FiMenu />}
              <span className="home-mobile-menu-label">Menu</span>
            </button>

            <ul className={`home-nav-links ${mobileNavOpen ? 'open' : ''}`}>
              <li>
                <button
                  type="button"
                  className={`home-nav-link ${activeNav === 'home' ? 'active' : ''}`}
                  onClick={() => scrollToSection('home')}
                >
                  Home
                </button>
              </li>
              <li>
                <button
                  type="button"
                  className={`home-nav-link ${activeNav === 'objectives' ? 'active' : ''}`}
                  onClick={() => scrollToSection('objectives')}
                >
                  Objectives
                </button>
              </li>
              <li>
                <button
                  type="button"
                  className={`home-nav-link ${activeNav === 'scope' ? 'active' : ''}`}
                  onClick={() => scrollToSection('scope')}
                >
                  Scope &amp; Limitations
                </button>
              </li>
              <li>
                <button
                  type="button"
                  className={`home-nav-link ${activeNav === 'contact' ? 'active' : ''}`}
                  onClick={() => scrollToSection('contact')}
                >
                  Contact
                </button>
              </li>
            </ul>
          </div>
        </nav>
      </div>
      <div className="home-header-spacer" style={{ height: `${headerSpacerHeight}px` }} aria-hidden="true" />

      {/* 3. HERO CAROUSEL SECTION */}
      <section id="home" className="home-hero">
        <div className="home-hero-slides" aria-hidden="true">
          {CAROUSEL_SLIDES.map((slide, idx) => (
            <div
              key={idx}
              className={`home-hero-slide ${idx === currentSlide ? 'active' : ''}`}
              style={{ backgroundImage: `url(${slide.src})` }}
              role="img"
              aria-label={slide.alt}
            />
          ))}
        </div>
        <div className="home-hero-overlay" />

        <div className="home-container home-hero-content">
          <span className="home-hero-eyebrow">
            {webpageConfig.smallTitle}
          </span>
          <h1 className="home-hero-title">
            {webpageConfig.bigTitle}
          </h1>
          <div className="home-hero-actions">
            <button
              type="button"
              className="home-btn-primary"
              onClick={() => scrollToSection('services')}
            >
              Our Services
            </button>
            <button
              type="button"
              className="home-btn-outline"
              onClick={() => scrollToSection('contact')}
            >
              Contact Now
            </button>
          </div>
        </div>
      </section>

      {/* 4. OVERLAPPING BEVEST ORANGE CTA BANNER */}
      <div className="home-container home-cta-wrapper">
        <div className="home-cta-bar">
          <h2 className="home-cta-text">Get your vest now</h2>
          <button
            type="button"
            className="home-cta-btn"
            onClick={handleOpenOrder}
          >
            Order Now
          </button>
        </div>
      </div>

      {/* 5. WHAT IS BEVEST & WHAT IT CAN DO (Layman's Terms) */}
      <section id="services" className="home-section" style={{ paddingTop: '1.75rem' }}>
        <div className="home-container home-two-col">
          <div>
            <span className="home-section-eyebrow">What Is BeVest</span>
            <h2 className="home-section-title">A Smart Safety Vest That Looks Out For Workers</h2>
            <p className="home-section-desc">
              <strong>BeVest</strong> is a smart safety vest built for everyday construction work. It connects a comfortable, sensor-equipped vest with an easy-to-use mobile app for Site Safety Officers and a live monitoring dashboard—automatically spotting falls, unsafe heart rates, high body heat, and urgent calls for help the moment they happen.
            </p>

            <div className="home-feature-pills">
              <div className="home-feature-pill">
                <div className="home-feature-pill-icon"><FiActivity /></div>
                <div>
                  <h4>Health Check</h4>
                  <p>Continuously watches heart rate and body temperature.</p>
                </div>
              </div>
              <div className="home-feature-pill">
                <div className="home-feature-pill-icon"><FiShield /></div>
                <div>
                  <h4>Fall Detection</h4>
                  <p>Automatically spots sudden falls, hard bumps, and stillness.</p>
                </div>
              </div>
              <div className="home-feature-pill">
                <div className="home-feature-pill-icon"><FiMapPin /></div>
                <div>
                  <h4>Location Tracking</h4>
                  <p>Helps safety officers find workers quickly on the jobsite.</p>
                </div>
              </div>
              <div className="home-feature-pill">
                <div className="home-feature-pill-icon"><FiBell /></div>
                <div>
                  <h4>SOS &amp; Check-In</h4>
                  <p>Two-way check-in alerts and a built-in help button.</p>
                </div>
              </div>
            </div>
          </div>

          <div>
            <span className="home-section-eyebrow">Our Capabilities</span>
            <h2 className="home-section-title">What BeVest Can Do</h2>
            <p className="home-section-desc" style={{ marginBottom: '1.25rem' }}>
              Every smart vest works quietly in the background to keep safety teams informed without getting in the way of daily construction work.
            </p>

            <div className="home-accordion">
              {CAPABILITIES.map((cap) => {
                const isOpen = openAccordion === cap.id;
                return (
                  <div key={cap.id} className="home-accordion-item">
                    <button
                      type="button"
                      className={`home-accordion-header ${isOpen ? 'open' : ''}`}
                      onClick={() => setOpenAccordion(isOpen ? '' : cap.id)}
                    >
                      <span>{cap.title}</span>
                      <span className="home-accordion-toggle">
                        {isOpen ? <FiMinus /> : <FiPlus />}
                      </span>
                    </button>
                    {isOpen && (
                      <div className="home-accordion-body">
                        {cap.body}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      </section>

      {/* 6. OBJECTIVES SECTION */}
      <section id="objectives" className="home-section home-section-alt">
        <div className="home-container">
          <div style={{ textAlign: 'center', maxWidth: '720px', margin: '0 auto' }}>
            <span className="home-section-eyebrow">Purpose &amp; Mission</span>
            <h2 className="home-section-title">Objectives of the Study</h2>
            <p className="home-section-desc" style={{ marginBottom: 0 }}>
              Key research and development goals guiding the design, implementation, and safety features of the BeVest system.
            </p>
          </div>

          <div className="home-cards-grid home-objectives-grid">
            {OBJECTIVES.map((obj) => {
              const IconComp = obj.icon;
              return (
                <div key={obj.num} className="home-card">
                  <div className="home-card-top">
                    <div className="home-card-icon"><IconComp /></div>
                    <span className="home-card-step">{obj.num}</span>
                  </div>
                  <h3>{obj.title}</h3>
                  <p>{obj.text}</p>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      {/* 7. SCOPE & LIMITATION SECTION */}
      <section id="scope" className="home-section">
        <div className="home-container">
          <div style={{ textAlign: 'center', maxWidth: '720px', margin: '0 auto' }}>
            <span className="home-section-eyebrow">Study Boundaries</span>
            <h2 className="home-section-title">Scope of the Study</h2>
            <p className="home-section-desc" style={{ marginBottom: 0 }}>
              Defines the intended users, wearable monitoring capabilities, and safety features covered by BeVest.
            </p>
          </div>

          <div className="home-cards-grid home-scope-grid">
            {SCOPE_ITEMS.map((item, idx) => {
              const IconComp = item.icon;
              return (
                <div key={idx} className="home-card">
                  <div className="home-card-icon"><IconComp /></div>
                  <h3>{item.title}</h3>
                  <p>{item.text}</p>
                </div>
              );
            })}
          </div>

          <div className="home-limitations-panel">
            <div className="home-limitations-header">
              <span className="home-section-eyebrow">Operational Constraints</span>
              <h3 className="home-limitations-title">Limitation of the Study</h3>
            </div>

            <div className="home-limitations-grid">
              {LIMITATIONS.map((limitation, idx) => (
                <div key={idx} className="home-limitation-item">
                  <div className="home-limitation-badge">
                    <FiAlertTriangle />
                  </div>
                  <p>{limitation}</p>
                </div>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* 8. CONTACT SECTION */}
      <section id="contact" className="home-section home-section-alt">
        <div className="home-container">
          <div className="home-contact-grid">
            <div className="home-contact-box">
              <div>
                <span className="home-section-eyebrow">Get In Touch</span>
                <h2 className="home-section-title" style={{ marginBottom: '0.75rem' }}>Contact BeVest</h2>
                <p className="home-section-desc" style={{ marginBottom: '1.5rem' }}>
                  Ready to equip your construction workforce with smart safety vests? Reach out to our team for inquiries, site deployments, or vest orders.
                </p>

                <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
                  <div className="home-contact-row">
                    <div className="home-contact-icon"><FiPhone /></div>
                    <div>
                      <div style={{ fontSize: '0.75rem', fontWeight: 700, color: '#64748b', textTransform: 'uppercase' }}>
                        Call Us
                      </div>
                      <a
                        href={`tel:${(webpageConfig.callUs || '').replace(/\s+/g, '')}`}
                        style={{ fontSize: '1.05rem', fontWeight: 700, color: '#0f172a', textDecoration: 'none' }}
                      >
                        {webpageConfig.callUs}
                      </a>
                    </div>
                  </div>

                  <div className="home-contact-row">
                    <div className="home-contact-icon"><FiMail /></div>
                    <div>
                      <div style={{ fontSize: '0.75rem', fontWeight: 700, color: '#64748b', textTransform: 'uppercase' }}>
                        Email Us
                      </div>
                      <a
                        href={`mailto:${webpageConfig.emailUs || ''}`}
                        style={{ fontSize: '1.05rem', fontWeight: 700, color: '#0f172a', textDecoration: 'none' }}
                      >
                        {webpageConfig.emailUs}
                      </a>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <div className="home-contact-box" style={{ background: 'linear-gradient(135deg, #1e293b 0%, #0f172a 100%)', color: '#ffffff', border: 'none' }}>
              <div>
                <span className="home-section-eyebrow" style={{ color: '#fb923c' }}>Deploy BeVest On Site</span>
                <h2 className="home-section-title" style={{ color: '#ffffff', marginBottom: '0.75rem' }}>
                  Equip Your Crew Today
                </h2>
                <p style={{ color: '#cbd5e1', fontSize: '0.95rem', lineHeight: 1.7, marginBottom: '1.75rem' }}>
                  Order verified BeVest IoT Smart Safety Vests for your construction site, or sign in to manage your existing contractors, officers, and active worker telemetry.
                </p>
              </div>

              <div style={{ display: 'flex', gap: '0.9rem', flexWrap: 'wrap' }}>
                <button type="button" className="home-btn-primary" onClick={handleOpenOrder}>
                  <FiLayers /> Order Now
                </button>
                <button type="button" className="home-btn-outline" onClick={onNavigateLogin}>
                  <FiLogIn /> Portal Login
                </button>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 9. FOOTER */}
      <footer className="home-footer">
        <div className="home-container home-footer-inner">
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.75rem' }}>
            <img src={logo} alt="BeVest" style={{ height: '32px', width: 'auto' }} />
            <span style={{ fontWeight: 700, color: '#ffffff' }}>BeVest Smart IoT Safety System</span>
          </div>
          <div style={{ fontSize: '0.82rem', color: '#94a3b8' }}>
            © {CURRENT_YEAR} BeVest. Monitor · Protect · Save Lives.
          </div>
        </div>
      </footer>

      {/* ORDER NOW MODAL */}
      {showOrderModal && (
        <div className="home-modal-overlay" onClick={() => setShowOrderModal(false)}>
          <div className="home-modal-card" onClick={(e) => e.stopPropagation()}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1rem', paddingBottom: '0.75rem', borderBottom: '1px solid #e2e8f0' }}>
              <div>
                <span style={{ fontSize: '0.72rem', fontWeight: 700, color: '#ea580c', textTransform: 'uppercase', letterSpacing: '0.06em' }}>
                  Get Your Vest Now
                </span>
                <h3 style={{ margin: '2px 0 0 0', fontSize: '1.25rem', fontWeight: 800, color: '#0f172a' }}>
                  Order BeVest Smart Safety Vests
                </h3>
              </div>
              <button
                type="button"
                onClick={() => setShowOrderModal(false)}
                style={{ background: '#f1f5f9', border: 'none', borderRadius: '6px', padding: '0.45rem', cursor: 'pointer', color: '#475569', display: 'flex' }}
              >
                <FiX />
              </button>
            </div>

            {orderSubmitted ? (
              <div style={{ textAlign: 'center', padding: '1rem 0' }}>
                <div style={{ width: '54px', height: '54px', borderRadius: '50%', background: '#dcfce7', color: '#16a34a', display: 'inline-flex', alignItems: 'center', justifyContent: 'center', fontSize: '1.65rem', marginBottom: '0.85rem' }}>
                  <FiCheckCircle />
                </div>
                <h4 style={{ margin: '0 0 0.5rem 0', fontSize: '1.15rem', color: '#0f172a' }}>Order Inquiry Received!</h4>
                <p style={{ fontSize: '0.88rem', color: '#475569', lineHeight: 1.55, marginBottom: '1.25rem' }}>
                  Thank you for choosing BeVest. Our deployment team will contact you shortly via email or phone. You may also reach us at <strong>{webpageConfig.callUs}</strong> or <strong>{webpageConfig.emailUs}</strong>.
                </p>
                <button type="button" className="home-btn-primary" onClick={() => setShowOrderModal(false)}>
                  Done
                </button>
              </div>
            ) : (
              <form onSubmit={handleSubmitOrder}>
                {orderError && (
                  <div className="error-message" style={{ marginBottom: '1rem', textAlign: 'left' }}>
                    {orderError}
                  </div>
                )}

                <div style={{ display: 'flex', flexDirection: 'column', gap: '0.85rem' }}>
                  <div>
                    <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                      COMPANY / CONTRACTOR NAME *
                    </label>
                    <input
                      type="text"
                      placeholder="e.g. BuildCorp Construction"
                      value={orderCompany}
                      onChange={(e) => setOrderCompany(e.target.value)}
                      className={`form-input${orderAttempted && !orderCompany.trim() ? ' input-error' : ''}`}
                      required
                    />
                  </div>

                  <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '0.75rem' }}>
                    <div>
                      <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                        CONTACT PERSON *
                      </label>
                      <input
                        type="text"
                        className={`form-input${orderAttempted && !orderName.trim() ? ' input-error' : ''}`}
                        placeholder="Full name"
                        value={orderName}
                        onChange={(e) => setOrderName(e.target.value)}
                        required
                      />
                    </div>
                    <div>
                      <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                        VEST QUANTITY *
                      </label>
                      <input
                        type="number"
                        min="1"
                        className={`form-input${orderAttempted && !orderQty ? ' input-error' : ''}`}
                        value={orderQty}
                        onChange={(e) => setOrderQty(e.target.value)}
                        required
                      />
                    </div>
                  </div>

                  <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '0.75rem' }}>
                    {(() => {
                      const emailErr = liveEmailError(orderEmail);
                      const isInvalid = Boolean(emailErr) || (orderAttempted && !orderEmail.trim());
                      return (
                        <div>
                          <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                            EMAIL ADDRESS *
                          </label>
                          <input
                            type="email"
                            className={`form-input${isInvalid ? ' input-error' : ''}`}
                            placeholder="name@company.com"
                            value={orderEmail}
                            onChange={(e) => setOrderEmail(e.target.value)}
                            required
                          />
                          {emailErr && <div className="field-error-text">{emailErr}</div>}
                        </div>
                      );
                    })()}
                    <div>
                      <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                        PHONE NUMBER *
                      </label>
                      <input
                        type="tel"
                        className={`form-input${orderAttempted && !orderPhone.trim() ? ' input-error' : ''}`}
                        placeholder="+63 917 000 0000"
                        value={orderPhone}
                        onChange={(e) => setOrderPhone(e.target.value)}
                        required
                      />
                    </div>
                  </div>

                  <div>
                    <label className="form-label" style={{ fontSize: '0.75rem', fontWeight: 700, display: 'block', marginBottom: '0.3rem' }}>
                      PROJECT SITE / NOTES
                    </label>
                    <textarea
                      className="form-input"
                      rows={2}
                      placeholder="Site location or preferred deployment schedule..."
                      value={orderNotes}
                      onChange={(e) => setOrderNotes(e.target.value)}
                      style={{ height: 'auto', paddingTop: '0.6rem' }}
                    />
                  </div>
                </div>

                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: '1.25rem', gap: '0.75rem', flexWrap: 'wrap' }}>
                  <span style={{ fontSize: '0.78rem', color: '#64748b' }}>
                    Or call <strong>{webpageConfig.callUs}</strong>
                  </span>
                  <div style={{ display: 'flex', gap: '0.6rem' }}>
                    <button
                      type="button"
                      className="btn-secondary"
                      onClick={() => setShowOrderModal(false)}
                    >
                      Cancel
                    </button>
                    <button
                      type="submit"
                      className="home-btn-primary"
                      disabled={orderSubmitting}
                      style={{ padding: '0.7rem 1.25rem' }}
                    >
                      <FiSend /> {orderSubmitting ? 'Submitting...' : 'Submit Order'}
                    </button>
                  </div>
                </div>
              </form>
            )}
          </div>
        </div>
      )}
    </div>
  );
};

export default HomePage;
