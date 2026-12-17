//
// Copyright 2026 the Spiral authors.
//
// SPDX-License-Identifier: AGPL-3.0-or-later
//
// Which commit of a sibling repo a generated file came from, for its header.
//
import { execFileSync } from "node:child_process";
import { basename } from "node:path";

// The last commit that touched `paths`, as `git describe` names it. Uncommitted changes there are refused: the header
// would name a commit the file didn't come from.
export const sourceOf = (repo, paths, fail, name = basename(repo)) => {
  const git = (...args) => {
    try {
      return execFileSync("git", ["-C", repo, ...args], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
    } catch {
      return fail(`${repo} is not a git checkout`);
    }
  };
  if (git("status", "--porcelain", "--", ...paths)) fail(`uncommitted changes in ${repo}: ${paths.join(", ")}`);
  const commit = git("log", "-1", "--format=%H", "--", ...paths);
  return `${name} at ${git("describe", "--tags", "--long", "--always", "--abbrev=12", commit)}`;
};

// A file is behind its source when its content differs, not when its source's history moved without changing it.
export const sameContent = (a, b) => withoutSource(a) === withoutSource(b);
const withoutSource = (text) => text.replace(/ at \S*[0-9a-f]{12}(?=[,. ])/g, "");
