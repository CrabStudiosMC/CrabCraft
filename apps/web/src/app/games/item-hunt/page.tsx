import HuntPage, { huntMetadata } from "../HuntPage";

export const metadata = huntMetadata("item");

export default function ItemHuntPage() {
  return <HuntPage kind="item" />;
}
