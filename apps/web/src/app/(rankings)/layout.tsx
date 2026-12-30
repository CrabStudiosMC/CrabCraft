import LeaderboardSwitcher from "@/components/LeaderboardSwitcher";

export default function RankingsLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <div className="min-h-screen pt-14 pb-16 sm:pt-24">
      <div className="container mx-auto px-4">
        <div className="text-center mb-3 sm:mb-5">
          <LeaderboardSwitcher />
        </div>
        {children}
      </div>
    </div>
  );
}
