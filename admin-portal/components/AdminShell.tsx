"use client";

import { useAuth } from "../lib/auth";
import { useRouter } from "next/navigation";

const NAV_ITEMS = [
  { key: "overview", label: "Overview", path: "/" },
  { key: "stores", label: "Stores", path: "/stores" },
  { key: "customers", label: "Customers", path: "/customers" },
  { key: "employees", label: "Employees", path: "/employees" },
  { key: "orders", label: "Orders & Payments", path: "/orders" },
  { key: "chats", label: "Chats & Audit", path: "/chats" },
  { key: "accounts", label: "Accounts", path: "/accounts" },
];

export default function AdminShell({
  children,
  activeKey,
}: {
  children: React.ReactNode;
  activeKey: string;
}) {
  const { email, signOut } = useAuth();
  const router = useRouter();

  return (
    <div style={{ minHeight: "100vh", background: "var(--canvas)" }}>
      <header
        style={{
          background: "#fff",
          borderBottom: "1px solid var(--mist)",
          padding: "12px 24px",
          display: "flex",
          justifyContent: "space-between",
          alignItems: "center",
          flexWrap: "wrap",
          gap: 16,
        }}
      >
        <div>
          <h1 style={{ margin: 0, fontSize: 20, color: "var(--forest)" }}>
            Duka Admin
          </h1>
          <span className="muted" style={{ fontSize: 12 }}>
            {email}
          </span>
        </div>

        <nav style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
          {NAV_ITEMS.map((item) => {
            const isActive = item.key === activeKey;
            return (
              <button
                key={item.key}
                onClick={() => router.push(item.path)}
                style={{
                  padding: "6px 14px",
                  fontSize: 13,
                  borderRadius: 6,
                  border: "1px solid var(--mist)",
                  background: isActive ? "var(--forest)" : "transparent",
                  color: isActive ? "#fff" : "var(--forest)",
                  cursor: "pointer",
                }}
              >
                {item.label}
              </button>
            );
          })}
        </nav>

        <button
          className="button secondary"
          onClick={() => signOut()}
          style={{ padding: "6px 14px", fontSize: 13 }}
        >
          Sign out
        </button>
      </header>

      <main style={{ maxWidth: 1200, margin: "0 auto", padding: 24 }}>
        {children}
      </main>
    </div>
  );
}