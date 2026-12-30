import { Suspense } from "react";
import type { Metadata } from "next";
import Image from "next/image";
import Link from "next/link";
import { ArrowRight } from "lucide-react";
import { FaDiscord } from "react-icons/fa";
import Squircle from "@/components/Squircle";

const title = "How to join CrabCraft – Minecraft Java SMP (17+)";
const description =
  "Apply for the CrabCraft whitelist on Discord. Check the Minecraft Java version, server address, age requirement and optional proximity voice chat setup.";

export const metadata: Metadata = {
  title: { absolute: title },
  description,
  alternates: { canonical: "/join" },
  openGraph: { title, description, url: "/join", images: ["/wrapped/1.webp"] },
};

async function OnlinePlayers() {
  const response = await fetch("https://api.crabcraft.net/players", {
    next: { revalidate: 30 },
    signal: AbortSignal.timeout(5000),
  }).catch(() => null);
  if (!response?.ok) return null;
  const data = await response.json().catch(() => null);
  if (typeof data?.count !== "number") return null;

  return (
    <div>
      <dt>Online now</dt>
      <dd>{data.count} {data.count === 1 ? "player" : "players"}</dd>
    </div>
  );
}

export default function JoinPage() {
  return (
    <article className="container mx-auto mt-16 max-w-6xl px-4 pb-12">
      <header className="relative overflow-hidden rounded-[2rem] bg-[#130f0c] text-white">
        <Image
          src="/wrapped/1.webp"
          alt="A timber building with a copper roof and hanging lanterns on CrabCraft"
          fill
          preload
          unoptimized
          className="object-cover"
        />
        <div className="absolute inset-0 bg-black/65 sm:bg-transparent sm:bg-gradient-to-r sm:from-black/90 sm:via-black/65 sm:to-black/10" />
        <div className="relative max-w-2xl p-6 py-10 sm:p-12">
          <h1 className="text-3xl font-bold tracking-tight text-balance sm:text-5xl">
            <span className="inline-block">How to join</span> CrabCraft
          </h1>
          <p className="mt-4 text-sm leading-relaxed text-pretty sm:text-base">
            CrabCraft is a whitelisted Minecraft survival server for players
            aged 17+. You’ll need a Java Edition account and Discord to apply.
          </p>
          <div className="mt-7 flex flex-wrap items-center gap-5">
            <a
              href="https://discord.crabcraft.net"
              target="_blank"
              rel="noopener noreferrer"
              data-umami-event="community-link-opened"
              data-umami-event-destination="Discord"
              data-umami-event-location="join"
              className="inline-flex items-center gap-3 rounded-full bg-orange-500 px-6 py-3.5 text-sm font-bold text-gray-950 transition-colors hover:bg-orange-400"
            >
              <FaDiscord className="size-5" aria-hidden="true" />
              Apply on Discord
              <span className="sr-only"> (opens in a new tab)</span>
            </a>
            <Link href="/gallery" className="inline-flex items-center gap-2 text-sm font-bold hover:text-orange-300">
              See player builds <ArrowRight className="size-4" aria-hidden="true" />
            </Link>
          </div>
        </div>
      </header>

      <div className="mt-10 grid items-start gap-10 lg:grid-cols-[1.5fr_1fr] lg:gap-16">
        <section>
          <h2 className="text-2xl font-bold sm:text-3xl">Getting whitelisted</h2>
          <ol className="mt-6 list-decimal space-y-6 pl-7 text-sm leading-7 text-gray-700 marker:text-xl marker:font-bold marker:text-orange-500 dark:text-gray-300 [&_h3]:mb-1 [&_h3]:text-base [&_h3]:font-bold [&_h3]:text-foreground [&_li]:pl-2">
            <li>
              <h3>Join our Discord</h3>
              Look for your private application channel. If it’s missing,
              select <strong>Open Application</strong> in the application hub.
            </li>
            <li>
              <h3>Tell us how you play</h3>
              Select <strong>Apply</strong>, enter your Java username and age,
              and tell us what you enjoy in Minecraft and why you want to join.
              Read the griefing and stealing policy and select <strong>I Agree</strong> so
              a moderator can review your application.
            </li>
            <li>
              <h3>Connect to crabcraft.net</h3>
              Once approved, your account is linked and whitelisted automatically.
              In Minecraft Java Edition, go to <strong>Multiplayer → Add Server</strong>,
              enter <strong>crabcraft.net</strong> as the server address and join.
              Stay in Discord to keep your whitelist access.
            </li>
          </ol>
        </section>

        <Squircle className="border border-line bg-paper-2 p-6 sm:p-8">
          <h2 className="text-xl font-bold">Server details</h2>
          <dl className="mt-4 divide-y divide-line text-sm [&_div]:flex [&_div]:flex-wrap [&_div]:justify-between [&_div]:gap-2 [&_div]:py-3 [&_dt]:text-gray-600 dark:[&_dt]:text-gray-400 [&_dd]:font-semibold">
            <div><dt>Address</dt><dd className="select-all">crabcraft.net</dd></div>
            <div><dt>Java Edition</dt><dd>26.4.1</dd></div>
            <div><dt>Minimum age</dt><dd>17 years</dd></div>
            <div><dt>Region</dt><dd>Europe</dd></div>
            <div><dt>Season 8 start</dt><dd><time dateTime="2027-01-02">2 January 2027</time></dd></div>
            <Suspense fallback={null}>
              <OnlinePlayers />
            </Suspense>
          </dl>
        </Squircle>
      </div>

      <section className="mt-12 grid gap-8 border-t border-line pt-10 text-sm leading-7 text-gray-700 sm:grid-cols-2 dark:text-gray-300 [&_a]:font-semibold [&_a]:underline [&_a]:decoration-orange-500 [&_a]:underline-offset-4 [&_h2]:mb-3 [&_h2]:text-xl [&_h2]:font-bold [&_h2]:text-foreground">
        <div>
          <h2>Do I need voice chat?</h2>
          <p>
            Simple Voice Chat is optional, but we strongly recommend it.
            You can talk to nearby players as you build or explore. Install
            our <a href="https://modrinth.com/modpack/crabcraft-modpack">official modpack</a> or
            add <a href="https://modrinth.com/mod/simple-voice-chat">Simple Voice Chat</a> to
            your client. We welcome players who can’t speak, too.
          </p>
        </div>
        <div>
          <h2>What’s survival like?</h2>
          <p>
            We’ve been building towns and running shops on our vanilla-style
            SMP since 2024. We start a new world each season. There are no
            land claims or paid ranks, and PvP requires consent. We back up
            the world so staff can undo griefing and theft. You’ll find the
            server rules near the bottom of our <Link href="/">homepage</Link>.
          </p>
        </div>
      </section>
    </article>
  );
}
