"use client";

import { useEffect, useMemo, useState } from "react";
import { useAuth } from "../../lib/auth";
import { Shop, TeamMessage, money } from "../../lib/supabase";
import AdminShell from "../../components/AdminShell";

export default function ChatsPage() {
  const { session, loading, isAdmin, supabase } = useAuth();
  const [teamMessages, setTeamMessages] = useState<TeamMessage[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [loadingData, setLoadingData] = useState(true);
  const [search, setSearch] = useState("");
  const [filterShop, setFilterShop] = useState("");

  useEffect(() => {
    if (!isAdmin) return;
    (async () => {
      const [{ data: msgRows }, { data: shopRows }] = await Promise.all([
        supabase.from("team_messages").select("*").order("timestamp_millis", { ascending: false }).limit(500),
        supabase.from("shops").select("id,name,category,district").limit(1000),
      ]);
      setTeamMessages((msgRows as TeamMessage[]) ?? []);
      setShops((shopRows as Shop[]) ?? []);
      setLoadingData(false);
    })();
  }, [supabase, isAdmin]);

  const shopMap = useMemo(() => {
    const m = new Map<string, Shop>();
    shops.forEach((s) => m.set(s.id, s));
    return m;
  }, [shops]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let result = teamMessages as TeamMessage[];
    if (filterShop) result = result.filter((m) => m.shop_id === filterShop);
    if (q) {
      result = result.filter(
        (m) =>
          m.text.toLowerCase().includes(q) ||
          m.sender_label.toLowerCase().includes(q) ||
          (shopMap.get(m.shop_id)?.name || "").toLowerCase().includes(q) ||
          m.thread_key.toLowerCase().includes(q)
      );
    }
    return result;
  }, [teamMessages, search, filterShop, shopMap]);

  if (loading) return <main style={{ padding: 40 }}>Loading…</main>;
  if (!session || !isAdmin) return <main style={{ padding: 40 }}><a href="/">← Back</a><h1>Admin access required</h1></main>;

  return (
    <AdminShell activeKey="chats">
      <div>
        <h2 style={{ margin: "0 0 16px", fontSize: 24 }}>Chats & Audit Logs</h2>
        <p className="muted" style={{ marginBottom: 16 }}>
          Team messages and client chat activity. Audit log of admin actions.
        </p>

        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: 16 }}>
          <input className="input" style={{ flex: 1, minWidth: 200 }} placeholder="Search messages, sender, shop…" value={search} onChange={(e) => setSearch(e.target.value)} />
          <select className="input" style={{ minWidth: 160 }} value={filterShop} onChange={(e) => setFilterShop(e.target.value)}>
            <option value="">All shops</option>
            {shops.map((s) => (
              <option key={s.id} value={s.id}>{s.name}</option>
            ))}
          </select>
        </div>

        {loadingData ? (
          <p className="muted">Loading…</p>
        ) : filtered.length === 0 ? (
          <p className="muted">No team messages found.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Time</th>
                <th>Shop</th>
                <th>Sender</th>
                <th>Role</th>
                <th>Thread</th>
                <th>Message</th>
                <th>Attachment</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((m) => (
                <tr key={m.id}>
                  <td style={{ fontSize: 12 }}>{new Date(m.timestamp_millis).toLocaleString()}</td>
                  <td>{shopMap.get(m.shop_id)?.name || "—"}</td>
                  <td>{m.sender_label || "—"}</td>
                  <td>
                    <span className="badge active">{m.sender_role}</span>
                  </td>
                  <td style={{ fontSize: 12 }}>{m.thread_key}</td>
                  <td style={{ fontSize: 13, maxWidth: 200, overflow: "hidden", textOverflow: "ellipsis" }}>
                    {m.text || "—"}
                  </td>
                  <td>{m.attachment_name ? "📎" : "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}

        <section style={{ marginTop: 32 }}>
          <h3 style={{ margin: "0 0 12px", fontSize: 18 }}>Audit Log</h3>
          <p className="muted">
            Audit entries for admin actions (shop flagging, account changes) are stored locally.
            No persistent audit table exists yet; actions are logged to the browser console.
          </p>
        </section>
      </div>
    </AdminShell>
  );
}