"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../lib/auth";
import { Shop, ClientSale, money } from "../lib/supabase";
import AdminShell from "../components/AdminShell";

export default function Home() {
  const { session, loading, isAdmin, email, signIn, signOut } = useAuth();

  if (loading) {
    return <main style={{ padding: 40 }}>Loading…</main>;
  }

  if (!session) {
    return <LoginScreen onSignIn={signIn} />;
  }

  if (!isAdmin) {
    return (
      <main style={{ padding: 40 }}>
        <h1>Not an admin</h1>
        <p className="muted">
          {email} is signed in but is not on the platform admin allowlist
          (<code>admin_users</code> table). Ask an existing admin to add you.
        </p>
        <button className="button secondary" onClick={() => signOut()}>
          Sign out
        </button>
      </main>
    );
  }

  return <Dashboard onSignOut={signOut} />;
}

function LoginScreen({ onSignIn }: { onSignIn: (email: string, password: string) => Promise<string | null> }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  return (
    <main style={{ maxWidth: 360, margin: "80px auto", padding: 24 }}>
      <div className="card">
        <h1 style={{ marginTop: 0 }}>Duka Admin</h1>
        <p className="muted">Platform administrator sign-in.</p>
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            setBusy(true);
            setError(await onSignIn(email, password));
            setBusy(false);
          }}
        >
          <input className="input" type="email" placeholder="Admin email" value={email}
            onChange={(e) => setEmail(e.target.value)} style={{ marginBottom: 10 }} required />
          <input className="input" type="password" placeholder="Password" value={password}
            onChange={(e) => setPassword(e.target.value)} style={{ marginBottom: 14 }} required />
          {error && <p style={{ color: "var(--clay)", fontSize: 13 }}>{error}</p>}
          <button className="button" disabled={busy} style={{ width: "100%" }}>
            {busy ? "Signing in…" : "Sign in"}
          </button>
        </form>
      </div>
    </main>
  );
}

function Dashboard({ onSignOut }: { onSignOut: () => void }) {
  const { supabase } = useAuth();
  const [shops, setShops] = useState<Shop[]>([]);
  const [sales, setSales] = useState<ClientSale[]>([]);
  const [members, setMembers] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    (async () => {
      const [{ data: shopRows }, { data: saleRows }, { data: memberRows }] = await Promise.all([
        supabase.from("shops").select("*").order("registered_at", { ascending: false }).limit(1000),
        supabase.from("client_sales").select("*").order("created_at", { ascending: false }).limit(1000),
        supabase.from("store_members").select("*").order("joined_at", { ascending: false }).limit(1000),
      ]);
      setShops((shopRows as Shop[]) ?? []);
      setSales((saleRows as ClientSale[]) ?? []);
      setMembers((memberRows as any[]) ?? []);
      setLoading(false);
    })();
  }, [supabase]);

  const totalShops = shops.length;
  const totalCustomers = useMemo(() => new Set(sales.map((s) => s.client_user_id)).size, [sales]);
  const totalRevenue = useMemo(() => sales.reduce((sum, s) => sum + (Number(s.total ?? 0)), 0), [sales]);
  const platformIncome = 0; // Not tracked in DB yet; derived from real fees when available
  const profit = 0; // Not tracked; derive from real recorded costs when available

  const sectorStats = useMemo(() => {
    const m = new Map<string, { count: number; revenue: number; activity: number }>();
    shops.forEach((s) => {
      const key = s.category || "Other";
      const cur = m.get(key) || { count: 0, revenue: 0, activity: 0 };
      cur.count += 1;
      m.set(key, cur);
    });
    sales.forEach((s) => {
      const shop = shops.find((sh) => sh.id === s.shop_id);
      const key = shop?.category || "Other";
      const cur = m.get(key) || { count: 0, revenue: 0, activity: 0 };
      cur.revenue += Number(s.total ?? 0);
      cur.activity += 1;
      m.set(key, cur);
    });
    return [...m.entries()]
      .map(([sector, stats]) => ({ sector, ...stats }))
      .sort((a, b) => b.revenue - a.revenue || b.count - a.count);
  }, [shops, sales]);

  const districtStats = useMemo(() => {
    const m = new Map<string, number>();
    shops.forEach((s) => {
      const d = s.district || "—";
      m.set(d, (m.get(d) ?? 0) + 1);
    });
    return [...m.entries()].sort((a, b) => b[1] - a[1]);
  }, [shops]);

  const now = Date.now();
  const week = 7 * 24 * 3600 * 1000;
  const month = 30 * 24 * 3600 * 1000;
  const newThisWeek = shops.filter((s) => now - new Date(s.registered_at).getTime() < week).length;
  const newThisMonth = shops.filter((s) => now - new Date(s.registered_at).getTime() < month).length;

  return (
    <AdminShell activeKey="overview">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Overview & Platform Insights</h2>
        <p className="muted" style={{ marginBottom: 24 }}>
          Real-time metrics computed from actual database records.
        </p>

        {/* KPI Cards */}
        <section className="stat-grid" style={{ marginBottom: 32 }}>
          <div className="card">
            <div className="muted">Total Shops</div>
            <div className="stat-number">{totalShops}</div>
          </div>
          <div className="card">
            <div className="muted">Total Customers</div>
            <div className="stat-number">{totalCustomers}</div>
            <div className="muted" style={{ fontSize: 11, marginTop: 4 }}>From confirmed orders</div>
          </div>
          <div className="card">
            <div className="muted">Revenue (GMV)</div>
            <div className="stat-number">{money(totalRevenue)}</div>
            <div className="muted" style={{ fontSize: 11, marginTop: 4 }}>From client sales</div>
          </div>
          <div className="card">
            <div className="muted">Platform Income</div>
            <div className="stat-number">{money(platformIncome)}</div>
            <div className="muted" style={{ fontSize: 11, marginTop: 4 }}>Subscriptions/commissions not tracked yet</div>
          </div>
          <div className="card">
            <div className="muted">Profit</div>
            <div className="stat-number">{money(profit)}</div>
            <div className="muted" style={{ fontSize: 11, marginTop: 4 }}>Costs not tracked yet</div>
          </div>
          <div className="card">
            <div className="muted">New this week</div>
            <div className="stat-number">{newThisWeek}</div>
          </div>
          <div className="card">
            <div className="muted">New this month</div>
            <div className="stat-number">{newThisMonth}</div>
          </div>
        </section>

        {/* Sector Performance */}
        <section style={{ marginBottom: 32 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Sector Performance (Strongest vs Weakest)</h3>
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 16 }}>
            <div className="card">
              <h4 style={{ margin: "0 0 8px", fontSize: 14, color: "var(--forest)" }}>Top-performing sectors</h4>
              {sectorStats.slice(0, 5).map((s, i) => (
                <div key={s.sector} style={{ display: "flex", justifyContent: "space-between", padding: "4px 0", borderBottom: "1px solid var(--mist)" }}>
                  <span>{i + 1}. {s.sector}</span>
                  <span><b>{s.count}</b> shops · <b>{s.activity}</b> orders · ₣{money(s.revenue)}</span>
                </div>
              ))}
              {sectorStats.length === 0 && <p className="muted">No data yet</p>}
            </div>
            <div className="card">
              <h4 style={{ margin: "0 0 8px", fontSize: 14, color: "var(--clay)" }}>Weakest sectors</h4>
              {sectorStats.slice(-5).reverse().map((s, i) => (
                <div key={s.sector} style={{ display: "flex", justifyContent: "space-between", padding: "4px 0", borderBottom: "1px solid var(--mist)" }}>
                  <span>{i + 1}. {s.sector}</span>
                  <span><b>{s.count}</b> shops · <b>{s.activity}</b> orders · ₣{money(s.revenue)}</span>
                </div>
              ))}
              {sectorStats.length === 0 && <p className="muted">No data yet</p>}
            </div>
          </div>
        </section>

        {/* Geographic Reach */}
        <section style={{ marginBottom: 32 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Geographic & Nationality Reach (by District)</h3>
          <table style={{ width: "100%", borderCollapse: "collapse" }}>
            <thead>
              <tr>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, fontWeight: 600, color: "var(--forest)" }}>District</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>Shops</th>
                <th style={{ padding: 8, textAlign: "left", fontSize: 13, color: "var(--ink)" }}>% of Total</th>
              </tr>
            </thead>
            <tbody>
              {districtStats.map(([dist, count]) => (
                <tr key={dist} style={{ borderBottom: "1px solid var(--mist)" }}>
                  <td style={{ padding: 8, fontSize: 13 }}>{dist}</td>
                  <td style={{ padding: 8, fontSize: 13 }}>{count}</td>
                  <td style={{ padding: 8, fontSize: 13 }}>
                    {totalShops > 0 ? ((count / totalShops) * 100).toFixed(1) + "%" : "0%"}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="muted" style={{ marginTop: 8, fontSize: 12 }}>
            Note: Country/nationality fields are not yet tracked in the DB. District data reflects Rwanda's administrative divisions.
          </p>
        </section>
      </div>
    </AdminShell>
  );
}